package com.restart.delivery_service.filter;

import com.restart.commons.security.CheminDeDecision;
import com.restart.commons.security.CheminInterne;
import com.restart.commons.security.CheminsPublics;
import com.restart.commons.security.GatewayClientIp;
import com.restart.commons.security.HMACSignatureUtil;
import com.restart.commons.security.PrivateNetworks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * Interdit l'accès direct au port du service : toute requête doit porter une
 * signature HMAC valide produite par le Gateway. Même contrat que les autres
 * services (voir {@link HMACSignatureUtil}) : {@code timestamp|path|method|requestId},
 * fenêtre anti-rejeu de 5 secondes.
 *
 * <p>Les chemins {@code /internal/**} sont exemptés de signature APRÈS la
 * vérification du pair TCP privé : ils restent réservés au réseau interne et sont
 * protégés par {@code X-Internal-Secret} ({@code AutorisationInterne}).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GatewayAccessWebFilter implements WebFilter, Ordered {

    private final HMACSignatureUtil hmacSignatureUtil;

    @Value("${gateway.secret.key:}")
    private String gatewaySecretKey;

    @Value("${management.server.port:-1}")
    private int portDeManagement;

    private static final CheminsPublics CHEMINS_PUBLICS = CheminsPublics.sondes()
            .pageDErreur()
            .documentationViaPasserelle()
            .construire();

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (com.restart.commons.security.PortDeManagement.estLeSien(exchange, portDeManagement)) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        // Le chemin BRUT (la signature HMAC porte sur la forme brute signée par le
        // Gateway) ; le chemin de DÉCISION est décodé (comme les pathMatchers).
        String path = request.getPath().value();
        String cheminDeDecision = CheminDeDecision.de(request);

        if (isPublicEndpoint(cheminDeDecision)) {
            return chain.filter(exchange);
        }

        if (gatewaySecretKey == null || gatewaySecretKey.isBlank()) {
            log.error("Aucun secret de passerelle configuré : toute requête est refusée");
            return forbidden(exchange, "Service mal configuré");
        }

        // Le PAIR TCP (jamais l'en-tête X-Client-Ip, forgeable) : dernier rempart,
        // le secret HMAC étant dans l'historique Git.
        String adresse = GatewayClientIp.pairTcp(exchange);
        if (!("localhost".equals(adresse) || PrivateNetworks.contient(adresse))) {
            log.warn("Accès direct bloqué depuis {} sur {}", adresse, path);
            return forbidden(exchange, "Requête hors Gateway");
        }

        // Appel inter-services : signature levée APRÈS le contrôle d'adresse privée.
        if (CheminInterne.correspond(path)) {
            return chain.filter(exchange);
        }

        String timestamp = request.getHeaders().getFirst("X-Gateway-Timestamp");
        String signature = request.getHeaders().getFirst("X-Gateway-Signature");
        String requestId = request.getHeaders().getFirst("X-Gateway-Request-Id");

        if (timestamp == null || signature == null || requestId == null) {
            log.warn("Accès direct bloqué (en-têtes Gateway absents) sur {}", path);
            return forbidden(exchange, "Requête hors Gateway : en-têtes de signature absents");
        }

        if (!hmacSignatureUtil.isTimestampValid(timestamp)) {
            log.warn("Horodatage expiré ou invalide sur {}", path);
            return forbidden(exchange, "Horodatage de requête expiré");
        }

        String signatureData = hmacSignatureUtil.buildSignatureData(
                timestamp, path, request.getMethod().name(), requestId);

        if (!hmacSignatureUtil.validateSignature(gatewaySecretKey, signatureData, signature)) {
            log.warn("Signature HMAC invalide sur {}", path);
            return forbidden(exchange, "Signature de requête invalide");
        }

        return chain.filter(exchange);
    }

    private boolean isPublicEndpoint(String path) {
        return CHEMINS_PUBLICS.contient(path);
    }

    private Mono<Void> forbidden(ServerWebExchange exchange, String reason) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);

        String body = String.format("{\"status\":403,\"error\":\"Forbidden\",\"message\":\"%s\"}", reason);
        return exchange.getResponse().writeWith(Mono.just(
                exchange.getResponse().bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
