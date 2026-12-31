package com.restart.delivery_service.util;

import com.restart.delivery_service.exception.DeliveryException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * L'identifiant du PARTENAIRE appelant, lu là où {@code PartnerApiAuthWebFilter}
 * l'a posé dans le contexte réactif (le {@code name} du principal = l'UUID du
 * partenaire).
 *
 * <p>Pendant du {@link AppelantDelivery} pour l'API machine-à-machine : l'identité
 * vient TOUJOURS du principal authentifié par clé + secret, jamais d'un paramètre.
 * Toute la portée (mes offres, mes missions) repose dessus. Un contexte vide ou un
 * {@code name} non-UUID rend 401 — l'authentification aurait dû poser l'un ou
 * l'autre, mais jamais autre chose.
 */
public final class AppelantPartenaire {

    private AppelantPartenaire() {
    }

    /** @return l'identifiant du partenaire appelant, ou 401 si absent/malformé. */
    public static Mono<UUID> identifiant() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(Authentication::getName)
                .flatMap(AppelantPartenaire::enUuid)
                .switchIfEmpty(Mono.error(
                        () -> new DeliveryException(HttpStatus.UNAUTHORIZED, "Authentification partenaire requise")));
    }

    private static Mono<UUID> enUuid(String valeur) {
        try {
            return Mono.just(UUID.fromString(valeur));
        } catch (IllegalArgumentException e) {
            return Mono.error(new DeliveryException(HttpStatus.UNAUTHORIZED, "Authentification partenaire requise"));
        }
    }
}
