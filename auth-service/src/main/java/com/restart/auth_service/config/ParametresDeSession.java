package com.abdatytch.auth_service.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * Le nombre maximum de sessions ACTIVES par compte, réglable et rechargeable à
 * chaud.
 *
 * <h2>Pourquoi un bean {@code @RefreshScope}</h2>
 *
 * La valeur est liée à la configuration ({@code auth.sessions.max-per-account},
 * donc pilotable par variable d'environnement via config-repo) et portée par un
 * bean {@code @RefreshScope} : un {@code POST /actuator/refresh} recrée ce bean,
 * et le service de jetons — qui lit {@link #maxParCompte()} à CHAQUE connexion —
 * applique aussitôt la nouvelle valeur, sans redémarrage.
 *
 * <h2>Sémantique</h2>
 *
 * À la connexion, si le compte atteint déjà ce plafond, la ou les sessions LES
 * PLUS ANCIENNES sont révoquées pour faire place à la nouvelle (fenêtre
 * glissante) : l'utilisateur n'est jamais enfermé dehors par des sessions
 * oubliées. Une valeur {@code <= 0} désactive le plafond.
 */
@Component
@RefreshScope
public class ParametresDeSession {

    private final int maxParCompte;

    public ParametresDeSession(
            @Value("${auth.sessions.max-per-account:5}") int maxParCompte) {
        this.maxParCompte = maxParCompte;
    }

    /** Nombre maximum de sessions actives par compte ; {@code <= 0} = pas de plafond. */
    public int maxParCompte() {
        return maxParCompte;
    }
}
