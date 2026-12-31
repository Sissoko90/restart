package com.restart.auth_service.web;

import com.restart.auth_service.exception.OAuth2TokenException;
import com.restart.auth_service.service.IOAuth2TokenService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Point d'entrée jetons OAuth2 (RFC 6749 §3.2), flot client_credentials.
 *
 * <p>Chemin réel {@code /oauth2/token} ; exposé publiquement par la passerelle
 * sous {@code /api/v1/oauth2/token}. Public (aucun JWT n'est présenté — c'est
 * justement un jeton que le client vient chercher), mais signé HMAC par la
 * passerelle : il n'est donc joignable qu'À TRAVERS elle, comme tout endpoint
 * du service.
 *
 * <p>Les identifiants du client voyagent dans le CORPS
 * ({@code application/x-www-form-urlencoded}, RFC 6749 §2.3.1). La lecture du
 * formulaire est non bloquante ({@code exchange.getFormData()}).
 *
 * <p>Le corps de réponse est construit à la main en {@code snake_case}, comme
 * {@code InternalJwtController} : la sérialisation ne dépend ainsi d'aucune
 * annotation ni de la version de Jackson (l'encodeur WebFlux est Jackson 3 en
 * Boot 4). {@code Cache-Control: no-store} est exigé par la RFC 6749 §5.1 — un
 * jeton ne doit jamais être mis en cache.
 */
@RestController
@RequestMapping("/oauth2")
public class OAuth2TokenController {

    private final IOAuth2TokenService tokenService;

    public OAuth2TokenController(IOAuth2TokenService tokenService) {
        this.tokenService = tokenService;
    }

    @PostMapping(value = "/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public Mono<ResponseEntity<Map<String, Object>>> token(ServerWebExchange exchange) {
        return exchange.getFormData().flatMap(form -> tokenService.delivrer(
                        premier(form, "grant_type"),
                        premier(form, "client_id"),
                        premier(form, "client_secret"),
                        premier(form, "scope"))
                .map(jeton -> {
                    Map<String, Object> corps = new LinkedHashMap<>();
                    corps.put("access_token", jeton.accessToken());
                    corps.put("token_type", jeton.tokenType());
                    corps.put("expires_in", jeton.expiresIn());
                    corps.put("scope", jeton.scope());
                    return ResponseEntity.ok()
                            .header(HttpHeaders.CACHE_CONTROL, "no-store")
                            .header(HttpHeaders.PRAGMA, "no-cache")
                            .body(corps);
                }))
                .onErrorResume(OAuth2TokenException.class, e -> Mono.just(
                        ResponseEntity.status(e.getStatus())
                                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                                .header(HttpHeaders.PRAGMA, "no-cache")
                                .body(erreur(e.getError(), e.getMessage()))));
    }

    private static String premier(MultiValueMap<String, String> form, String cle) {
        return form == null ? null : form.getFirst(cle);
    }

    private static Map<String, Object> erreur(String code, String description) {
        Map<String, Object> corps = new LinkedHashMap<>();
        corps.put("error", code);
        if (description != null) {
            corps.put("error_description", description);
        }
        return corps;
    }
}
