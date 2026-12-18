package com.restart.gateway_service.security;

import com.restart.commons.politique.SnapshotPolitique;
import com.restart.commons.security.ClesRedisSecurite;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Cache des paramètres de politique de sécurité lus par le gateway : le débit
 * autorisé (rate-limiting) et le blocage long des adresses en force brute.
 *
 * <h2>Pourquoi un cache, et pas une lecture par requête</h2>
 *
 * Le débit est lu sur le chemin de CHAQUE requête ; un {@code HGET} par requête
 * ajouterait un aller-retour Redis au chemin critique. On rafraîchit donc
 * l'instantané périodiquement, hors du chemin requête, et les points
 * d'application lisent la copie mémoire.
 *
 * <p>Lecture en <b>DB0</b> via {@code securityPublishedRedisTemplate}, là où
 * security-service publie — jamais via le template par défaut du gateway (DB3),
 * vide pour ces clés (voir le correctif maintenance/géoloc).
 */
@Component
public class CachePolitiqueGateway {

    private final SnapshotPolitique snapshot = new SnapshotPolitique();
    private final ReactiveRedisTemplate<String, String> securityPublishedRedis;

    public CachePolitiqueGateway(
            @Qualifier("securityPublishedRedisTemplate")
            ReactiveRedisTemplate<String, String> securityPublishedRedis) {
        this.securityPublishedRedis = securityPublishedRedis;
    }

    @PostConstruct
    public void init() {
        rafraichir();
    }

    @Scheduled(fixedDelayString = "${gateway.politique.refresh-ms:30000}")
    public void rafraichir() {
        securityPublishedRedis.<String, String>opsForHash()
                .entries(ClesRedisSecurite.HACHAGE_POLITIQUE)
                .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .doOnNext(snapshot::mettreAJour)
                .onErrorResume(erreur -> Mono.empty())
                .subscribe();
    }

    /**
     * Débit/minute dicté par la politique, ou {@code defaut} (la configuration
     * locale du gateway) si la politique est absente/illisible.
     */
    public int debitParMinute(int defaut) {
        return snapshot.entier(ClesRedisSecurite.CLE_POLITIQUE_DEBIT_PAR_MINUTE, defaut);
    }

    /**
     * Le blocage LONG d'une adresse reconnue en force brute est-il actif ?
     * Repli <b>false</b> : par défaut, on garde le blocage court (la valeur
     * historique du recorder), jamais un bannissement long par surprise.
     */
    public boolean blocageLongActif() {
        return snapshot.booleen(ClesRedisSecurite.CLE_POLITIQUE_BLOCAGE_LONG, false);
    }

    /**
     * Durée du blocage long, en minutes, ou {@code defaut} si non définie.
     */
    public int dureeBlocageLongMinutes(int defaut) {
        return snapshot.entier(ClesRedisSecurite.CLE_POLITIQUE_DUREE_BLOCAGE_LONG, defaut);
    }
}
