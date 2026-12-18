package com.restart.payment_service.security;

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
 * signature HMAC valide produite par la passerelle. Même contrat que les autres
 * services de base (timestamp|path|method|requestId, fenêtre anti-rejeu 5 s).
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

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        // Port de management (181xx) : isolé réseau, hors passerelle. Pas de
        // signature exigée (le collecteur Prometheus scrute en direct) ; la
        // chaîne Security du port reste en vigueur.
        if (com.restart.commons.security.PortDeManagement.estLeSien(exchange, portDeManagement)) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        // Chemin BRUT (signé par la passerelle), distinct du chemin de décision décodé.
        String path = request.getPath().value();
        String cheminDeDecision = CheminDeDecision.de(request);

        if (isPublicEndpoint(cheminDeDecision)) {
            return chain.filter(exchange);
        }

        if (gatewaySecretKey == null || gatewaySecretKey.isBlank()) {
            log.error("Aucun secret de passerelle configuré : toute requête est refusée");
            return forbidden(exchange, "Service mal configuré");
        }

        String adresse = GatewayClientIp.pairTcp(exchange);
        if (!("localhost".equals(adresse) || PrivateNetworks.contient(adresse))) {
            log.warn("Accès direct bloqué depuis {} sur {}", adresse, path);
            return forbidden(exchange, "Requête hors Gateway");
        }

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

    private static final CheminsPublics CHEMINS_PUBLICS = CheminsPublics.sondes()
            .pageDErreur()
            .documentationViaPasserelle()
            .construire();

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
