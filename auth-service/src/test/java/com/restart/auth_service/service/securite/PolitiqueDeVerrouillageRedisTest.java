package com.abdatytch.auth_service.service.securite;

import com.abdatytch.auth_service.service.securite.PolitiqueDeVerrouillage.SeuilVerrouillage;
import com.abdatytch.commons.security.ClesRedisSecurite;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveHashOperations;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Arrays;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Le lecteur de politique de verrouillage : il lit {@code security:politique}
 * et, surtout, se replie proprement quand la politique est absente ou illisible.
 *
 * <p>C'est la logique NEUVE de ce cablage. Les tests de verrouillage lui
 * substituent un stub : sans ce test-ci, le parsing et le repli ne seraient
 * couverts par rien.
 */
@SuppressWarnings("unchecked")
@DisplayName("Lecture de la politique de verrouillage publiee")
class PolitiqueDeVerrouillageRedisTest {

    /** Seuil et duree par defaut (config locale auth.lockout.*), pour le repli. */
    private static final int SEUIL_DEFAUT = 5;
    private static final int DUREE_DEFAUT = 15;

    private PolitiqueDeVerrouillageRedis avecReponse(Mono<List<String>> reponse) {
        ReactiveRedisTemplate<String, String> redis = mock(ReactiveRedisTemplate.class);
        ReactiveHashOperations<String, String, String> hash = mock(ReactiveHashOperations.class);
        when(redis.<String, String>opsForHash()).thenReturn(hash);
        when(hash.multiGet(eq(ClesRedisSecurite.HACHAGE_POLITIQUE), anyCollection()))
                .thenReturn(reponse);
        return new PolitiqueDeVerrouillageRedis(redis, SEUIL_DEFAUT, DUREE_DEFAUT);
    }

    @Test
    @DisplayName("une politique presente est lue, pas la config locale")
    void politiquePresente() {
        PolitiqueDeVerrouillageRedis lecteur = avecReponse(Mono.just(List.of("3", "20")));

        StepVerifier.create(lecteur.charger())
                .expectNext(new SeuilVerrouillage(3, 20))
                .verifyComplete();
    }

    @Test
    @DisplayName("des champs absents (null) se replient sur la config locale")
    void champsAbsents() {
        // multiGet rend une liste de la bonne taille, avec null pour les cles
        // absentes du hash. Chaque champ se replie independamment.
        PolitiqueDeVerrouillageRedis lecteur = avecReponse(Mono.just(Arrays.asList(null, null)));

        StepVerifier.create(lecteur.charger())
                .expectNext(new SeuilVerrouillage(SEUIL_DEFAUT, DUREE_DEFAUT))
                .verifyComplete();
    }

    @Test
    @DisplayName("une valeur non numerique se replie, sans lever")
    void valeurNonNumerique() {
        PolitiqueDeVerrouillageRedis lecteur = avecReponse(Mono.just(Arrays.asList("abc", "0")));

        // "abc" -> repli seuil ; "0" n'est pas strictement positif -> repli duree.
        StepVerifier.create(lecteur.charger())
                .expectNext(new SeuilVerrouillage(SEUIL_DEFAUT, DUREE_DEFAUT))
                .verifyComplete();
    }

    @Test
    @DisplayName("une panne de Redis se replie sur la config locale, sans lever")
    void redisEnPanne() {
        PolitiqueDeVerrouillageRedis lecteur =
                avecReponse(Mono.error(new IllegalStateException("redis indisponible")));

        StepVerifier.create(lecteur.charger())
                .expectNext(new SeuilVerrouillage(SEUIL_DEFAUT, DUREE_DEFAUT))
                .verifyComplete();
    }
}
