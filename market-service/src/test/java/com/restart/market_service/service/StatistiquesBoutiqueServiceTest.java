package com.restart.market_service.service;

import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.StatistiquesBoutique;
import com.restart.market_service.enums.StatutBoutique;
import io.r2dbc.spi.Row;
import io.r2dbc.spi.RowMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.RowsFetchSpec;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L'agregation du tableau de bord d'UN vendeur.
 *
 * <h2>Ce qui est verifie</h2>
 *
 * <ul>
 *   <li>La boutique est resolue par le SUJET du jeton (anti-IDOR) : on
 *       n'agrege jamais sur un identifiant recu en parametre.</li>
 *   <li>Les quatre requetes (decomptes d'articles, stock, avis, serie par jour)
 *       sont correctement recollees dans le {@link StatistiquesBoutique} rendu,
 *       chaque colonne a sa place.</li>
 *   <li>Les deux branches de normalisation : {@code nombre(null) == 0} et
 *       {@code moyenne(null) == 0}, pour qu'une base vide rende des zeros et non
 *       une {@code NullPointerException}.</li>
 *   <li>Sans boutique, l'appelant ne lit rien : le flux se termine a vide.</li>
 * </ul>
 *
 * <p>{@code DatabaseClient} est simule par sa chaine fluide : chaque
 * {@code map(BiFunction)} est RELLEMENT invoque avec une ligne stub, de sorte
 * que le mappeur de chaque requete (et les helpers {@code nombre}/{@code moyenne})
 * est effectivement execute — c'est la seule facon d'en couvrir les branches.
 */
@DisplayName("StatistiquesBoutiqueService")
class StatistiquesBoutiqueServiceTest {

    private static final String SUJET = "vendeur-1";
    private static final UUID BOUTIQUE = UUID.randomUUID();

    private DatabaseClient db;
    private DatabaseClient.GenericExecuteSpec spec;
    private IBoutiqueService boutiques;
    private StatistiquesBoutiqueService service;

    @BeforeEach
    void preparer() {
        db = mock(DatabaseClient.class);
        spec = mock(DatabaseClient.GenericExecuteSpec.class);
        boutiques = mock(IBoutiqueService.class);
        when(db.sql(anyString())).thenReturn(spec);
        when(spec.bind(anyString(), any())).thenReturn(spec);
        service = new StatistiquesBoutiqueService(db, boutiques);
        when(boutiques.mienne(SUJET)).thenReturn(Mono.just(boutique(BOUTIQUE)));
    }

    /**
     * Branche la chaine fluide sur une LIGNE donnee : chaque {@code map} est
     * invoque avec {@code row}, et la valeur calculee ressort par {@code one()}
     * (decomptes) ou {@code all()} (serie par jour).
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void lignesRendent(Row row) {
        RowMetadata meta = mock(RowMetadata.class);
        when(spec.map(any(BiFunction.class))).thenAnswer(invocation -> {
            BiFunction<Row, RowMetadata, Object> mappeur = invocation.getArgument(0);
            Object valeur = mappeur.apply(row, meta);
            RowsFetchSpec fetch = mock(RowsFetchSpec.class);
            when(fetch.one()).thenReturn(Mono.just(valeur));
            when(fetch.all()).thenReturn(Flux.just(valeur));
            return fetch;
        });
    }

    @Test
    @DisplayName("recolle chaque colonne a sa place dans la synthese")
    void agregationComplete() {
        LocalDate jour = LocalDate.of(2026, 1, 15);
        Row row = ligne(10L, 6L, 2L, 1L, 7L, 3L, 120L, 4L,
                new BigDecimal("4.5"), jour, 5L);
        lignesRendent(row);

        StepVerifier.create(service.pourLeVendeur(SUJET, 30))
                .assertNext(s -> {
                    assertThat(s.produitsTotal()).isEqualTo(10);
                    assertThat(s.produitsApprouves()).isEqualTo(6);
                    assertThat(s.produitsEnModeration()).isEqualTo(2);
                    assertThat(s.produitsRejetes()).isEqualTo(1);
                    assertThat(s.produitsActifs()).isEqualTo(7);
                    assertThat(s.produitsInactifs()).isEqualTo(3);
                    assertThat(s.stockTotal()).isEqualTo(120);
                    assertThat(s.variantesEnRupture()).isEqualTo(4);
                    // La requete AVIS relit les colonnes `total` et `en_moderation`.
                    assertThat(s.avisTotal()).isEqualTo(10);
                    assertThat(s.avisEnModeration()).isEqualTo(2);
                    assertThat(s.noteMoyenne()).isEqualTo(4.5);
                    assertThat(s.fenetreJours()).isEqualTo(30);
                    assertThat(s.produitsParJour()).hasSize(1);
                    assertThat(s.produitsParJour().get(0).jour()).isEqualTo(jour);
                    assertThat(s.produitsParJour().get(0).valeur()).isEqualTo(5);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("une base vide rend des zeros, pas une erreur (branches null)")
    void colonnesNulles() {
        Row row = ligne(null, null, null, null, null, null, null, null, null, null, null);
        lignesRendent(row);

        StepVerifier.create(service.pourLeVendeur(SUJET, 7))
                .assertNext(s -> {
                    assertThat(s.produitsTotal()).isZero();
                    assertThat(s.stockTotal()).isZero();
                    assertThat(s.variantesEnRupture()).isZero();
                    assertThat(s.avisTotal()).isZero();
                    assertThat(s.noteMoyenne()).isZero();
                    assertThat(s.fenetreJours()).isEqualTo(7);
                    assertThat(s.produitsParJour()).hasSize(1);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("sans boutique, l'appelant ne lit rien")
    void sansBoutique() {
        when(boutiques.mienne(SUJET)).thenReturn(Mono.empty());

        StepVerifier.create(service.pourLeVendeur(SUJET, 30)).verifyComplete();
    }

    // ------------------------------------------------------------- helpers

    private static Row ligne(Long total, Long approuves, Long enModeration, Long rejetes,
                             Long actifs, Long inactifs, Long stockTotal, Long rupture,
                             BigDecimal noteMoyenne, LocalDate jour, Long n) {
        Row row = mock(Row.class);
        when(row.get("total", Long.class)).thenReturn(total);
        when(row.get("approuves", Long.class)).thenReturn(approuves);
        when(row.get("en_moderation", Long.class)).thenReturn(enModeration);
        when(row.get("rejetes", Long.class)).thenReturn(rejetes);
        when(row.get("actifs", Long.class)).thenReturn(actifs);
        when(row.get("inactifs", Long.class)).thenReturn(inactifs);
        when(row.get("stock_total", Long.class)).thenReturn(stockTotal);
        when(row.get("rupture", Long.class)).thenReturn(rupture);
        when(row.get("note_moyenne", BigDecimal.class)).thenReturn(noteMoyenne);
        when(row.get("jour", LocalDate.class)).thenReturn(jour);
        when(row.get("n", Long.class)).thenReturn(n);
        return row;
    }

    private static BoutiqueResponse boutique(UUID id) {
        return new BoutiqueResponse(id, null, "Sankadi", null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null,
                StatutBoutique.APPROUVEE, null, null, null, LocalDateTime.now(), null, null);
    }
}
