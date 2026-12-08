package com.abdatytch.gateway_service.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Les plafonds de débit, rendus RÉGLABLES et RECHARGEABLES À CHAUD.
 *
 * <h2>Pourquoi un bean {@code @RefreshScope} et non des constantes</h2>
 *
 * Les seuils vivaient en {@code static final} dans {@link RedisRateLimitWebFilter} :
 * les changer exigeait une recompilation et un redémarrage. Les voici liés à la
 * configuration ({@code gateway.ratelimit.*}, donc pilotables par variable
 * d'environnement via config-repo) et portés par un bean {@code @RefreshScope} :
 * un {@code POST /actuator/refresh} (déjà exposé sur le gateway) recrée ce bean,
 * et le filtre — qui lit ses accesseurs à CHAQUE requête — prend aussitôt les
 * nouvelles valeurs, sans redémarrage.
 *
 * <h2>Les valeurs par défaut n'affaiblissent rien</h2>
 *
 * Elles reprennent exactement les constantes d'origine (5 / 50 / 100 par minute).
 * En l'absence de toute configuration, le comportement est identique à avant.
 */
@Component
@RefreshScope
public class ParametresDeDebit {

    /** Surfaces d'authentification ANONYMES (login, inscription, OTP, reset). */
    private final int publicAuth;
    /** Espace d'administration. */
    private final int admin;
    /** Tout le reste, dont les actions de gestion AUTHENTIFIÉES. */
    private final int protege;
    /** Fenêtre glissante du compteur, en secondes. */
    private final long fenetreSecondes;

    public ParametresDeDebit(
            @Value("${gateway.ratelimit.public-auth:5}") int publicAuth,
            @Value("${gateway.ratelimit.admin:50}") int admin,
            @Value("${gateway.ratelimit.protege:100}") int protege,
            @Value("${gateway.ratelimit.fenetre-secondes:60}") long fenetreSecondes) {
        this.publicAuth = publicAuth;
        this.admin = admin;
        this.protege = protege;
        this.fenetreSecondes = fenetreSecondes;
    }

    public int publicAuth() {
        return publicAuth;
    }

    public int admin() {
        return admin;
    }

    public int protege() {
        return protege;
    }

    public Duration fenetre() {
        return Duration.ofSeconds(fenetreSecondes);
    }
}
