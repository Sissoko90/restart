package com.abdatytch.auth_service.service.securite;

import com.abdatytch.commons.security.ClesRedisSecurite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Lit {@code security:politique} (Redis DB0) pour le verrouillage de compte.
 *
 * <p>Deux champs seulement : le seuil de tentatives et la duree du verrou.
 * security-service valide deja type et bornes a l'ecriture ; ce lecteur ne
 * refait pas cette validation, il se protege seulement de l'absence et du texte
 * non numerique, en se repliant alors sur {@code auth.lockout.*}. Une politique
 * illisible (Redis en panne, cle absente) ne doit JAMAIS laisser un compte sans
 * seuil : le repli reproduit exactement le comportement d'avant ce cablage.
 *
 * <p>La lecture passe par {@code securityPublishedRedisTemplate}, epingle sur
 * DB0 ou security ECRIT — et non par le template par defaut d'auth-service,
 * pour ne pas rendre ce controle dependant de la base propre d'auth
 * (voir {@link com.abdatytch.auth_service.config.PolitiquePublieeRedisConfig}).
 */
@Component
public class PolitiqueDeVerrouillageRedis implements PolitiqueDeVerrouillage {

    private static final Logger log = LoggerFactory.getLogger(PolitiqueDeVerrouillageRedis.class);

    private final ReactiveRedisTemplate<String, String> redis;
    private final int seuilParDefaut;
    private final int dureeParDefaut;

    public PolitiqueDeVerrouillageRedis(
            @Qualifier("securityPublishedRedisTemplate") ReactiveRedisTemplate<String, String> redis,
            @Value("${auth.lockout.max-attempts}") int seuilParDefaut,
            @Value("${auth.lockout.duration-minutes}") int dureeParDefaut) {
        this.redis = redis;
        this.seuilParDefaut = seuilParDefaut;
        this.dureeParDefaut = dureeParDefaut;
    }

    @Override
    public Mono<SeuilVerrouillage> charger() {
        return redis.<String, String>opsForHash()
                .multiGet(ClesRedisSecurite.HACHAGE_POLITIQUE,
                        List.of(ClesRedisSecurite.CLE_POLITIQUE_MAX_TENTATIVES,
                                ClesRedisSecurite.CLE_POLITIQUE_DUREE_VERROUILLAGE))
                .map(valeurs -> new SeuilVerrouillage(
                        entier(valeur(valeurs, 0), seuilParDefaut),
                        entier(valeur(valeurs, 1), dureeParDefaut)))
                .defaultIfEmpty(parDefaut())
                .onErrorResume(erreur -> {
                    log.warn("Politique de verrouillage illisible ({}) : repli sur auth.lockout.* local",
                            erreur.getClass().getSimpleName());
                    return Mono.just(parDefaut());
                });
    }

    private SeuilVerrouillage parDefaut() {
        return new SeuilVerrouillage(seuilParDefaut, dureeParDefaut);
    }

    private static String valeur(List<String> valeurs, int index) {
        return valeurs != null && valeurs.size() > index ? valeurs.get(index) : null;
    }

    /** Parse un entier strictement positif, sinon le repli. */
    private static int entier(String brut, int repli) {
        if (brut == null || brut.isBlank()) {
            return repli;
        }
        try {
            int valeur = Integer.parseInt(brut.trim());
            return valeur > 0 ? valeur : repli;
        } catch (NumberFormatException e) {
            return repli;
        }
    }
}
