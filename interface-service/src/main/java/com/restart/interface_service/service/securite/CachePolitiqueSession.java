package com.restart.interface_service.service.securite;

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
 * Cache des durées de session de la politique de sécurité, pour le TTL du jeton
 * d'accès émis par interface-service (l'autorité JWT).
 *
 * <p>Instantané rafraîchi toutes les 30 s depuis {@code security:politique} en
 * <b>DB0</b>, pour ne pas lire Redis à chaque émission de jeton. Les accesseurs
 * rendent {@code -1} quand le paramètre est absent/illisible, et l'appelant se
 * replie alors sur sa configuration locale ({@code jwt.dev.expiration}).
 */
@Component
public class CachePolitiqueSession {

    private final SnapshotPolitique snapshot = new SnapshotPolitique();
    private final ReactiveRedisTemplate<String, String> securityPublishedRedis;

    public CachePolitiqueSession(
            @Qualifier("securityPublishedRedisTemplate")
            ReactiveRedisTemplate<String, String> securityPublishedRedis) {
        this.securityPublishedRedis = securityPublishedRedis;
    }

    @PostConstruct
    public void init() {
        rafraichir();
    }

    @Scheduled(fixedDelayString = "${interface.politique.refresh-ms:30000}")
    public void rafraichir() {
        securityPublishedRedis.<String, String>opsForHash()
                .entries(ClesRedisSecurite.HACHAGE_POLITIQUE)
                .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .doOnNext(snapshot::mettreAJour)
                .onErrorResume(erreur -> Mono.empty())
                .subscribe();
    }

    /** Durée de session CLIENT en minutes, ou {@code -1} si non définie. */
    public int dureeSessionUtilisateurMinutes() {
        return snapshot.entier(ClesRedisSecurite.CLE_POLITIQUE_SESSION_UTILISATEUR, -1);
    }

    /** Durée de session ADMINISTRATION en minutes, ou {@code -1} si non définie. */
    public int dureeSessionAdminMinutes() {
        return snapshot.entier(ClesRedisSecurite.CLE_POLITIQUE_SESSION_ADMIN, -1);
    }
}
