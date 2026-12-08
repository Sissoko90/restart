package com.abdatytch.auth_service.service.securite;

import reactor.core.publisher.Mono;

/**
 * Seuil de tentatives et duree de verrouillage <b>EFFECTIFS</b> : la politique
 * publiee par security-service quand elle est disponible, la configuration
 * locale d'auth-service ({@code auth.lockout.*}) en repli.
 *
 * <p>Interface — et non classe concrete injectee — pour que le verrouillage se
 * teste sans Redis : un test fournit un seuil fixe, et
 * {@code AccountLockoutServiceImpl} ne sait pas d'ou la valeur vient.
 */
public interface PolitiqueDeVerrouillage {

    /**
     * Resout le seuil et la duree ensemble, en une lecture.
     *
     * <p>Ne leve jamais : une politique illisible (Redis en panne, cle absente,
     * valeur non numerique) se replie sur la configuration locale. Un compte ne
     * doit pas se retrouver sans seuil parce que le cache est indisponible.
     */
    Mono<SeuilVerrouillage> charger();

    /** Seuil de tentatives et duree du verrou (minutes), resolus ensemble. */
    record SeuilVerrouillage(int seuil, int dureeMinutes) {}
}
