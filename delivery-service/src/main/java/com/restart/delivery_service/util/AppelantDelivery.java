package com.restart.delivery_service.util;

import com.restart.delivery_service.exception.DeliveryException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;

/**
 * L'identifiant de l'appelant ({@code sub} du JWT), lu là où
 * {@code JwtAuthenticationWebFilter} l'a posé dans le contexte réactif.
 *
 * <p>L'identité vient TOUJOURS du jeton, jamais d'un paramètre : un identifiant
 * reçu du client laisserait agir au nom d'un autre. Toute la portée (ma mission,
 * ma course) repose sur cette valeur. Même forme qu'{@code AppelantGeo}.
 */
public final class AppelantDelivery {

    private AppelantDelivery() {
    }

    /** @return le {@code sub} de l'appelant, ou 401 si le contexte est vide. */
    public static Mono<String> identifiant() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(Authentication::getName)
                .switchIfEmpty(Mono.error(
                        () -> new DeliveryException(
                                org.springframework.http.HttpStatus.UNAUTHORIZED,
                                "Session requise")));
    }
}
