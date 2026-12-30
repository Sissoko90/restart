package com.restart.analytics_service.filter;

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
 * Interdit l'acces direct au port du service : toute requete doit porter une
 * signature HMAC valide produite par le Gateway.
 *
 * <p>Meme contrat que les autres services (voir {@link HMACSignatureUtil}) :
 * {@code timestamp|path|method|requestId}, fenetre anti-rejeu de 5 secondes.
 * Calque exact de geo-service.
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
        // PORT DE MANAGEMENT (181xx) : isole reseau, hors passerelle. Pas de
        // signature HMAC exigee ici — le collecteur Prometheus scrute en direct.
        if (com.restart.commons.security.PortDeManagement.estLeSien(exchange, portDeManagement)) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        // Le chemin BRUT, et non getURI().getPath() qui le DECODE : la signature
        // HMAC porte sur la forme brute, telle qu'elle circule sur le reseau.
        String path = request.getPath().value();
        // Le chemin de DECISION, decode, distinct du chemin SIGNE : la question
        // "ce chemin est-il public" se decide sur le chemin decode, comme les
        // pathMatchers de SecurityConfig.
        String cheminDeDecision = CheminDeDecision.de(request);

        if (isPublicEndpoint(cheminDeDecision)) {
            return chain.filter(exchange);
        }

        // Un secret vide refuse TOUT, au lieu de valider n'importe quoi.
        if (gatewaySecretKey == null || gatewaySecretKey.isBlank()) {
            log.error("Aucun secret de passerelle configure : toute requete est refusee");
            return forbidden(exchange, "Service mal configure");
        }

        // Le reseau source, dernier rempart : le PAIR TCP, et non X-Client-Ip
        // (que le Gateway pose mais qu'un appelant direct peut forger).
        String adresse = GatewayClientIp.pairTcp(exchange);
        if (!("localhost".equals(adresse) || PrivateNetworks.contient(adresse))) {
            log.warn("Acces direct bloque depuis {} sur {}", adresse, path);
            return forbidden(exchange, "Requete hors Gateway");
        }

        // Appel inter-services : la signature de passerelle est levee. APRES le
        // controle d'adresse, et l'ordre compte. X-Internal-Secret est verifie par
        // AutorisationInterne dans la chaine de securite.
        if (CheminInterne.correspond(path)) {
            return chain.filter(exchange);
        }

        String timestamp = request.getHeaders().getFirst("X-Gateway-Timestamp");
        String signature = request.getHeaders().getFirst("X-Gateway-Signature");
        String requestId = request.getHeaders().getFirst("X-Gateway-Request-Id");

        if (timestamp == null || signature == null || requestId == null) {
            log.warn("Acces direct bloque (en-tetes Gateway absents) sur {}", path);
            return forbidden(exchange, "Requete hors Gateway : en-tetes de signature absents");
        }

        if (!hmacSignatureUtil.isTimestampValid(timestamp)) {
            log.warn("Horodatage expire ou invalide sur {}", path);
            return forbidden(exchange, "Horodatage de requete expire");
        }

        String signatureData = hmacSignatureUtil.buildSignatureData(
                timestamp, path, request.getMethod().name(), requestId);

        if (!hmacSignatureUtil.validateSignature(gatewaySecretKey, signatureData, signature)) {
            log.warn("Signature HMAC invalide sur {}", path);
            return forbidden(exchange, "Signature de requete invalide");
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
