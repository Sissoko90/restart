package com.abdatytch.auth_service.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * La duree du verrou pose par « ce n'est pas moi », reglable et rechargeable a
 * chaud.
 *
 * <h2>Pourquoi un bean {@code @RefreshScope}</h2>
 *
 * La valeur est liee a la configuration ({@code securite.pas-moi.verrou-minutes},
 * donc pilotable par variable d'environnement {@code SECURITE_PASMOI_VERROU_MINUTES}
 * via config-repo) et portee par un bean {@code @RefreshScope}, exactement comme
 * {@link ParametresDeSession}. Un {@code POST /actuator/refresh} recree ce bean,
 * et {@code SecuriteController} — qui lit {@link #verrouMinutes()} a CHAQUE
 * desaveu — applique aussitot la nouvelle duree, sans redemarrage.
 *
 * <h2>Semantique</h2>
 *
 * Quand une personne desavoue une connexion ou une activation (« ce n'est pas
 * moi »), le compte est verrouille pour cette duree, toutes sessions coupees.
 * Une valeur {@code <= 0} se replie sur le defaut cote service de verrouillage :
 * un verrou de duree nulle ne verrouillerait rien.
 */
@Component
@RefreshScope
public class ParametresDePasMoi {

    private final int verrouMinutes;

    public ParametresDePasMoi(
            @Value("${securite.pas-moi.verrou-minutes:10080}") int verrouMinutes) {
        this.verrouMinutes = verrouMinutes;
    }

    /** Duree du verrou « pas moi », en minutes (defaut 10080 = 7 jours). */
    public int verrouMinutes() {
        return verrouMinutes;
    }
}
