package com.restart.delivery_service.filter;

import com.restart.delivery_service.service.PartenaireApiAuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Authentifie le SYSTÈME d'un partenaire sur {@code /partner/**} : intégration
 * machine-à-machine, SANS JWT utilisateur (personne n'est connecté). Le système
 * présente sa clé publique + son secret en en-têtes ; ce filtre les résout en un
 * principal {@code ROLE_PARTENAIRE} dont le {@code name} est l'identifiant du
 * partenaire — exactement le seam qu'{@code AppelantPartenaire} relira.
 *
 * <h2>Pourquoi un filtre séparé du JWT</h2>
 *
 * Le {@code JwtAuthenticationWebFilter} n'agit que sur un {@code Authorization:
 * Bearer} ; une requête partenaire n'en porte pas, elle le traverse donc intacte.
 * Ce filtre n'agit QUE sur {@code /partner/**} : tout autre chemin passe sans y
 * toucher, pour ne jamais interférer avec l'identité JWT des surfaces humaines.
 *
 * <h2>Place dans la chaîne</h2>
 *
 * Enregistré au niveau AUTHENTICATION (voir {@code SecurityConfig}). L'accès
 * direct au port est déjà barré en amont par {@code GatewayAccessWebFilter}
 * (signature HMAC de la passerelle) : {@code /partner/**} n'est ni public ni
 * interne, il exige donc le HMAC comme toute autre route. L'authentification
 * partenaire est la couche d'identité PAR-DESSUS ce rempart réseau.
 *
 * <h2>Échec opaque</h2>
 *
 * Clé absente/inconnue/révoquée, secret faux ou partenaire non recevable : un
 * seul et même 401, sans dire laquelle. Le service ne révèle jamais si la clé
 * existe — sinon il deviendrait un oracle d'énumération.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PartnerApiAuthWebFilter implements WebFilter {

    /** Chemin APRÈS réécriture passerelle : {@code /api/v1/partner} → {@code /partner}. */
    private static final String PREFIXE_PARTENAIRE = "/partner/";
    private static final String ENTETE_CLE = "X-Partner-Key";
    private static final String ENTETE_SECRET = "X-Partner-Secret";
    private static final String ROLE_PARTENAIRE = "ROLE_PARTENAIRE";

    private final PartenaireApiAuthService authentification;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String chemin = exchange.getRequest().getPath().value();
        if (!estCheminPartenaire(chemin)) {
            return chain.filter(exchange);
        }

        String cle = exchange.getRequest().getHeaders().getFirst(ENTETE_CLE);
        String secret = exchange.getRequest().getHeaders().getFirst(ENTETE_SECRET);

        return authentification.authentifier(cle, secret)
                .flatMap(partenaireId -> {
                    var authentication = new UsernamePasswordAuthenticationToken(
                            partenaireId.toString(),
                            null,
                            List.of(new SimpleGrantedAuthority(ROLE_PARTENAIRE)));
                    log.debug("Appel partenaire authentifié pour {}", partenaireId);
                    return chain.filter(exchange)
                            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
                })
                // empty = identifiants invalides : 401 opaque, aucune suite de chaîne.
                .switchIfEmpty(Mono.defer(() -> nonAutorise(exchange, chemin)));
    }

    private boolean estCheminPartenaire(String chemin) {
        return chemin.startsWith(PREFIXE_PARTENAIRE) || chemin.equals("/partner");
    }

    private Mono<Void> nonAutorise(ServerWebExchange exchange, String chemin) {
        log.warn("Authentification partenaire refusée sur {}", chemin);
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        return exchange.getResponse().setComplete();
    }
}
