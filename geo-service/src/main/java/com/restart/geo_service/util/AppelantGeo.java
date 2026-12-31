package com.restart.geo_service.util;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/**
 * Identifiant de l'appelant (sub du JWT), lu une seule fois là où
 * {@code JwtAuthenticationWebFilter} l'a posé dans le contexte réactif.
 */
public final class AppelantGeo {

    private AppelantGeo() {
    }

    /** @return le sub de l'appelant, ou 401 si le contexte est vide. */
    public static Mono<String> identifiant() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(Authentication::getName)
                .switchIfEmpty(Mono.error(
                        new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session requise")));
    }
}
