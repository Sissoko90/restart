package com.restart.analytics_service.recommendation;

import com.restart.analytics_service.client.ClientCatalogueMarket;
import com.restart.analytics_service.client.ClientCatalogueMarket.CarteProduit;
import com.restart.analytics_service.dto.response.RecommandationResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveZSetOperations;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * La reco ne rend QUE ce que market confirme visible, et dans l'ordre de
 * popularite.
 *
 * <h2>Ce que ce test fixe</h2>
 *
 * Le contrat « honnete » de la reco : un candidat populaire que market ne rend
 * pas (supprime, en moderation, boutique suspendue) DOIT disparaitre du
 * resultat, et les cartes rendues par market — dont l'ordre n'est pas
 * significatif — sont reordonnees par le score du classement. On simule donc un
 * classement de trois produits dont market n'en declare que deux visibles, dans
 * un ordre different, et on exige que le troisieme soit absent et les deux autres
 * dans l'ordre de popularite.
 */
class RecoServiceTest {

    private static final String CLE_GLOBAL = "populaire:global";

    private final ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ReactiveZSetOperations<String, String> zset = mock(ReactiveZSetOperations.class);
    private final ClientCatalogueMarket market = mock(ClientCatalogueMarket.class);

    private final RecoService service = new RecoService(redis, market, 12, 4, 10);

    private static CarteProduit carte(UUID id, String nom) {
        return new CarteProduit(id, UUID.randomUUID(), "Boutique", UUID.randomUUID(),
                nom, 1000L, "XOF", null, 0, List.of("https://img/" + nom));
    }

    @Test
    @DisplayName("un candidat invisible est exclu ; les visibles gardent l'ordre de popularite")
    void filtreInvisibleEtPreserveOrdre() {
        UUID idA = UUID.randomUUID();
        UUID idB = UUID.randomUUID();
        UUID idC = UUID.randomUUID();

        when(redis.opsForZSet()).thenReturn(zset);
        // reverseRangeWithScores rend le plus populaire d'abord : A(10) > B(5) > C(1).
        when(zset.reverseRangeWithScores(eq(CLE_GLOBAL), any()))
                .thenReturn(Flux.just(
                        TypedTuple.of(idA.toString(), 10.0),
                        TypedTuple.of(idB.toString(), 5.0),
                        TypedTuple.of(idC.toString(), 1.0)));

        // market ne declare visibles que A et C (B invisible), et dans le desordre.
        when(market.cartesVisibles(nullable(String.class), anyList()))
                .thenReturn(Mono.just(List.of(carte(idC, "C"), carte(idA, "A"))));

        StepVerifier.create(service.accueil(null, true))
                .assertNext(reco -> {
                    assertThat(reco.items())
                            .extracting(RecommandationResponse.Item::produitId)
                            .containsExactly(idA, idC); // B exclu, ordre de popularite
                    assertThat(reco.items())
                            .extracting(RecommandationResponse.Item::nom)
                            .containsExactly("A", "C");
                    assertThat(reco.items().get(0).score()).isEqualTo(10.0);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("classement vide : liste vide, jamais un produit invente")
    void classementVideRendListeVide() {
        when(redis.opsForZSet()).thenReturn(zset);
        when(zset.reverseRangeWithScores(eq(CLE_GLOBAL), any())).thenReturn(Flux.empty());

        StepVerifier.create(service.accueil(null, true))
                .assertNext(reco -> assertThat(reco.items()).isEmpty())
                .verifyComplete();
    }
}
