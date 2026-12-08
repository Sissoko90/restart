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
 * Cache du débit autorisé par la politique de sécurité, pour le plafond de
 * rate-limiting du gateway.
 *
 * <h2>Pourquoi un cache, et pas une lecture par requête</h2>
 *
 * {@link RedisRateLimitWebFilter} s'exécute sur CHAQUE requête. Lire
 * {@code security:politique} dans Redis à chaque requête ajouterait un
 * aller-retour réseau au chemin critique (le filtre fait déjà un INCR). On
 * rafraîchit donc la valeur périodiquement, hors du chemin requête, et le
 * filtre lit la copie mémoire.
 *
 * <p>Lecture en <b>DB0</b> via {@code securityPublishedRedisTemplate}, là où
 * security-service publie — jamais via le template par défaut du gateway (DB3),
 * qui est vide pour ces clés (voir le correctif maintenance/géoloc).
 */
@Component
public class CachePolitiqueDebit {

    private final SnapshotPolitique snapshot = new SnapshotPolitique();
    private final ReactiveRedisTemplate<String, String> securityPublishedRedis;

    public CachePolitiqueDebit(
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
                // Une panne de Redis garde l'instantané précédent : le plafond
                // ne doit pas s'effondrer parce que le cache est injoignable.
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
}
