package com.restart.gateway_service.security;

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
    /**
     * Exempter le trafic loopback du plafond. Par défaut {@code false} : voir
     * {@link #exemptLoopback()}.
     */
    private final boolean exemptLoopback;

    public ParametresDeDebit(
            @Value("${gateway.ratelimit.public-auth:5}") int publicAuth,
            @Value("${gateway.ratelimit.admin:50}") int admin,
            @Value("${gateway.ratelimit.protege:100}") int protege,
            @Value("${gateway.ratelimit.fenetre-secondes:60}") long fenetreSecondes,
            @Value("${gateway.ratelimit.exempt-loopback:false}") boolean exemptLoopback) {
        this.publicAuth = publicAuth;
        this.admin = admin;
        this.protege = protege;
        this.fenetreSecondes = fenetreSecondes;
        this.exemptLoopback = exemptLoopback;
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

    /**
     * Faut-il exempter du plafond le trafic dont le pair TCP est loopback ?
     *
     * <p>Par défaut {@code false}. Activé EN DÉVELOPPEMENT
     * ({@code gateway.ratelimit.exempt-loopback: true}), où navigateur et
     * passerelle partagent l'hôte et où la rafale de chargement du tableau de
     * bord admin dépasserait sinon le plafond.
     *
     * <p>Laissé à {@code false} EN PRODUCTION : un reverse-proxy co-localisé qui
     * relaie en {@code 127.0.0.1} rendrait sinon tout le trafic « loopback » et
     * désactiverait le plafond pour tout le monde. Le défaut sûr garantit qu'à
     * moins d'une activation explicite, le loopback reste plafonné.
     */
    public boolean exemptLoopback() {
        return exemptLoopback;
    }
}
