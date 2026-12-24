package com.restart.security_service.security;

/*
 * Reprise du patron de quotas-service et setting-service, deliberement a
 * l'identique.
 *
 * LE DEFAUT CORRIGE : security-service n'avait NI SecurityConfig, NI filtre
 * d'acces, NI filtre JWT — alors qu'il est route et que ses endpoints decident
 * de la politique de securite de toute la plateforme (pays bloques, regles
 * d'IP, fenetres de maintenance, seuils).
 *
 * `spring-boot-starter-security` etant au classpath sans aucune chaine
 * declaree, l'auto-configuration de Spring Boot s'appliquait : un utilisateur
 * `user` au mot de passe GENERE et journalise au demarrage, et aucun controle
 * de role. Un jeton porteur de la plateforme n'y etait pas accepte, donc les
 * sept endpoints etaient en pratique injoignables par la passerelle.
 *
 * Et son `AppelantAdministrateur` lit l'identite dans le SecurityContext avec
 * un javadoc affirmant « pose par JwtAuthenticationWebFilter » — ce filtre
 * n'existait pas ici. L'auteur de chaque decision de securite, que ce service
 * ecrit en base pour servir de preuve, n'aurait jamais pu etre renseigne.
 */

import com.restart.commons.security.JwksKeyProvider;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.List;

/**

 * Validation du JWT émis par interface-service.
 *
 * <p>Conforme à docs/JWT-CONTRACT.md : clé résolue par le {@code kid} de l'en-tête JWS,
 * émetteur contrôlé, audience du service exigée, rôle dérivé des claims validés
 * (jamais d'un header HTTP).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthenticationWebFilter implements WebFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwksKeyProvider jwksKeyProvider;

    @Value("${jwt.issuer:interface-service}")
    private String expectedIssuer;

    @Value("${jwt.audience:security-service}")
    private String expectedAudience;

    /**
     * L'analyseur JWT, construit UNE fois.
     *
     * <p>{@code Jwts.parser()...build()} etait appele a chaque requete portant
     * un jeton. Or {@code build()} de jjwt fait une recherche
     * {@link java.util.ServiceLoader}, qui <b>lit des JAR sur le disque</b> :
     * un appel bloquant sur une EventLoop, sur le chemin de chaque requete
     * authentifiee.
     *
     * <p>Cacher l'analyseur est sur : {@code keyLocator()} resout la cle au
     * moment de l'analyse, par le {@code kid} de l'en-tete JWS, donc la rotation
     * de cles continue de fonctionner. Voir
     * {@code media-service/JwtAuthenticationWebFilter} pour la trace qui l'a
     * revele.
     */
    private volatile io.jsonwebtoken.JwtParser parser;

    /**
     * Construit l'analyseur apres l'injection des {@code @Value}.
     *
     * <p>Et non dans le constructeur, ou l'emetteur et l'audience attendus
     * seraient encore nuls.
     */
    @jakarta.annotation.PostConstruct
    void construireLAnalyseur() {
        parser = Jwts.parser()
                .keyLocator(entete -> jwksKeyProvider.keyLocator().locate(entete))
                .requireIssuer(expectedIssuer)
                .requireAudience(expectedAudience)
                .build();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String authHeader = exchange.getRequest().getHeaders().getFirst("Authorization");

        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            return chain.filter(exchange);
        }

        String token = authHeader.substring(BEARER_PREFIX.length());

        // L'échec de VALIDATION du jeton (parse) est capté AVANT le flatMap et
        // converti en Optional vide, pour NE capturer QUE cet échec. Si le
        // onErrorResume englobait la chaîne aval, il attraperait aussi les erreurs
        // métier du gestionnaire (4xx/5xx), les prendrait pour un jeton rejeté et
        // rejouerait la chaîne — d'où un 401 et une double exécution. On n'utilise
        // pas non plus switchIfEmpty : chain.filter rend un Mono<Void> vide MÊME en
        // succès, ce qui le redéclencherait. Un seul chain.filter par requête.
        return Mono.fromCallable(() -> parse(token))
                .map(java.util.Optional::of)
                .onErrorResume(error -> {
                    log.warn("JWT rejeté : {}", error.getMessage());
                    return Mono.just(java.util.Optional.<Claims>empty());
                })
                .flatMap(jeton -> {
                    if (jeton.isEmpty()) {
                        return chain.filter(exchange);
                    }
                    Claims claims = jeton.get();
                    String role = extractRole(claims);
                    var authentication = new UsernamePasswordAuthenticationToken(
                            claims.getSubject(),
                            null,
                            List.of(new SimpleGrantedAuthority(normalizeRole(role))));
                    // Un libellé reconnaissable pour le journal d'audit (« bloqué
                    // par … »), déposé en details. Le principal reste le sujet
                    // (UUID), stable ; AppelantAdministrateur préfère ce libellé.
                    authentication.setDetails(libelleLisible(claims));

                    log.debug("JWT valide pour {} (rôle {})", claims.getSubject(), role);

                    return chain.filter(exchange)
                            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
                });
    }

    private Claims parse(String token) {
        // L'analyseur construit au demarrage : le reconstruire ici ferait une
        // lecture disque sur une EventLoop. Voir le champ.
        return parser
                .parseSignedClaims(token)
                .getPayload();
    }

    /**

     * Ordre normatif défini par docs/JWT-CONTRACT.md : primaryRole, puis roles, puis role.
     */
    private String extractRole(Claims claims) {
        Object primaryRole = claims.get("primaryRole");
        if (primaryRole instanceof String role && !role.isBlank()) {
            return role;
        }

        Object roles = claims.get("roles");
        if (roles instanceof String role && !role.isBlank()) {
            return role;
        }
        if (roles instanceof Collection<?> collection && !collection.isEmpty()) {
            Object first = collection.iterator().next();
            if (first != null) {
                return first.toString();
            }
        }

        Object role = claims.get("role");
        return role != null ? role.toString() : "USER";
    }

    private String normalizeRole(String role) {
        return role.startsWith("ROLE_") ? role : "ROLE_" + role;
    }

    /**
     * Libellé lisible de l'acteur pour le journal d'audit : le premier claim
     * humain présent (email, puis nom, puis username), à défaut le sujet. Le
     * journal doit nommer une personne, pas afficher un UUID opaque.
     */
    private String libelleLisible(Claims claims) {
        for (String cle : List.of("email", "name", "preferred_username", "username")) {
            Object valeur = claims.get(cle);
            if (valeur instanceof String texte && !texte.isBlank()) {
                return texte;
            }
        }
        return claims.getSubject();
    }
}
