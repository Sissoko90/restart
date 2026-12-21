package com.restart.auth_service.service.securite;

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
 * Cache des paramètres de politique lus par auth-service sur le chemin de
 * connexion (obligation de contact vérifié, complexité du mot de passe, second
 * facteur obligatoire, expiration du mot de passe…).
 *
 * <p>Instantané rafraîchi toutes les 30 s depuis {@code security:politique} en
 * <b>DB0</b> ({@code securityPublishedRedisTemplate}), pour ne pas lire Redis à
 * chaque connexion. Chaque accesseur se replie sur une valeur par défaut
 * <b>sûre</b> : quand la politique est illisible, auth garde le comportement le
 * plus strict (ex. exiger le contact vérifié), jamais un relâchement.
 */
@Component
public class CachePolitiqueAuth {

    private final SnapshotPolitique snapshot = new SnapshotPolitique();
    private final ReactiveRedisTemplate<String, String> securityPublishedRedis;

    public CachePolitiqueAuth(
            @Qualifier("securityPublishedRedisTemplate")
            ReactiveRedisTemplate<String, String> securityPublishedRedis) {
        this.securityPublishedRedis = securityPublishedRedis;
    }

    @PostConstruct
    public void init() {
        rafraichir();
    }

    @Scheduled(fixedDelayString = "${auth.politique.refresh-ms:30000}")
    public void rafraichir() {
        securityPublishedRedis.<String, String>opsForHash()
                .entries(ClesRedisSecurite.HACHAGE_POLITIQUE)
                .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .doOnNext(snapshot::mettreAJour)
                .onErrorResume(erreur -> Mono.empty())
                .subscribe();
    }

    /**
     * Faut-il exiger l'adresse vérifiée pour se connecter par courriel ?
     * Repli <b>true</b> : sur politique illisible, on garde l'exigence (sûr).
     */
    public boolean emailConfirmeObligatoire() {
        return snapshot.booleen(ClesRedisSecurite.CLE_POLITIQUE_EMAIL_OBLIGATOIRE, true);
    }

    /** Idem pour la connexion par téléphone. Repli <b>true</b>. */
    public boolean telephoneConfirmeObligatoire() {
        return snapshot.booleen(ClesRedisSecurite.CLE_POLITIQUE_TELEPHONE_OBLIGATOIRE, true);
    }

    /**
     * Le motif de complexité du mot de passe est-il imposé ? Repli <b>true</b> :
     * sur politique illisible, on garde l'exigence de complexité (sûr).
     */
    public boolean complexiteMotDePasseImposee() {
        return snapshot.booleen(ClesRedisSecurite.CLE_POLITIQUE_COMPLEXITE_MDP, true);
    }

    /**
     * Le second facteur est-il obligatoire pour l'ADMINISTRATION ? Repli
     * <b>true</b> : un compte d'administration doit porter un second facteur
     * (comportement historique codé en dur) ; sur politique illisible, on le
     * garde.
     */
    public boolean deuxiemeFacteurObligatoireAdmin() {
        return snapshot.booleen(ClesRedisSecurite.CLE_POLITIQUE_2FA_OBLIGATOIRE_ADMIN, true);
    }

    /**
     * Le second facteur est-il obligatoire pour les comptes CLIENTS ? Repli
     * <b>false</b> : par défaut le 2FA client est opt-in (comportement
     * historique) ; on ne verrouille pas les clients sur une panne de cache.
     */
    public boolean deuxiemeFacteurObligatoireUtilisateur() {
        return snapshot.booleen(ClesRedisSecurite.CLE_POLITIQUE_2FA_OBLIGATOIRE_UTILISATEUR, false);
    }

    /**
     * L'export RGPD en libre-service est-il autorisé ? Repli <b>true</b> : le
     * droit d'accès (RGPD art. 15) reste ouvert si la politique est illisible ;
     * le drapeau ne sert qu'à SUSPENDRE volontairement le parcours.
     */
    public boolean exportLibreServiceAutorise() {
        return snapshot.booleen(ClesRedisSecurite.CLE_POLITIQUE_EXPORT_LIBRE_SERVICE, true);
    }
}
