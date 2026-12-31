package com.restart.delivery_service.filter;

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
 * <p>Conforme à docs/JWT-CONTRACT.md : clé résolue par le {@code kid}, émetteur
 * contrôlé, audience du service exigée, rôle dérivé des claims validés (jamais
 * d'un header HTTP).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthenticationWebFilter implements WebFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwksKeyProvider jwksKeyProvider;

    @Value("${jwt.issuer:interface-service}")
    private String expectedIssuer;

    @Value("${jwt.audience:delivery-service}")
    private String expectedAudience;

    /**
     * L'analyseur JWT, construit UNE fois : {@code Jwts.parser()...build()} fait
     * une recherche {@link java.util.ServiceLoader} (lecture disque) — bloquant
     * sur l'EventLoop si refait à chaque requête. {@code keyLocator()} résout la
     * clé au moment de l'analyse, donc la rotation de clés fonctionne toujours.
     */
    private volatile io.jsonwebtoken.JwtParser parser;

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

        // L'échec de VALIDATION est capté AVANT le flatMap et converti en Optional
        // vide, pour NE capturer QUE cet échec : un onErrorResume englobant la
        // chaîne aval prendrait une erreur métier pour un jeton rejeté et
        // rejouerait la chaîne (401 + double exécution). Un seul chain.filter par
        // requête, choisi selon que le jeton a été validé.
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

                    log.debug("JWT valide pour {} (rôle {})", claims.getSubject(), role);

                    return chain.filter(exchange)
                            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
                });
    }

    private Claims parse(String token) {
        return parser.parseSignedClaims(token).getPayload();
    }

    /** Ordre normatif docs/JWT-CONTRACT.md : primaryRole, puis roles, puis role. */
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
}
