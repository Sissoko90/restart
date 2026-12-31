package com.restart.delivery_service.service;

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

import java.time.LocalDate;
import java.util.Map;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L'agrégation du tableau de bord des livraisons.
 *
 * <h2>Ce qui est vérifié</h2>
 *
 * <ul>
 *   <li>Les six requêtes (par statut, délai moyen, charge, dette par devise, deux
 *       séries) sont recollées à leur place dans le {@code StatistiquesLivraison}
 *       rendu, chaque colonne lue au bon nom.</li>
 *   <li>Les familles dérivées ({@code livrees}/{@code enCours}/{@code enEchec}) se
 *       calculent par regroupement des statuts, un statut absent valant 0.</li>
 *   <li>Une base vide rend des zéros, pas une {@code NullPointerException} (branche
 *       {@code nombre(null)}).</li>
 * </ul>
 *
 * <p>{@code DatabaseClient} est simulé par sa chaîne fluide : chaque
 * {@code map(BiFunction)} est RÉELLEMENT invoqué avec une ligne stub, de sorte que
 * chaque mappeur (et le helper {@code nombre}) s'exécute vraiment.
 */
@DisplayName("StatistiquesLivraisonService")
class StatistiquesLivraisonServiceTest {

    private DatabaseClient db;
    private DatabaseClient.GenericExecuteSpec spec;
    private StatistiquesLivraisonService service;

    @BeforeEach
    void preparer() {
        db = mock(DatabaseClient.class);
        spec = mock(DatabaseClient.GenericExecuteSpec.class);
        when(db.sql(anyString())).thenReturn(spec);
        when(spec.bind(anyString(), any())).thenReturn(spec);
        service = new StatistiquesLivraisonService(db);
    }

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
    @DisplayName("recolle chaque colonne à sa place dans la synthèse")
    void agregationComplete() {
        LocalDate jour = LocalDate.of(2026, 1, 15);
        lignesRendent(ligne("LIVREE", 4L, 42L, 3L, 2L, "XOF", 15000L, jour));

        StepVerifier.create(service.tableauDeBord(30))
                .assertNext(s -> {
                    // Une seule ligne de statut LIVREE : total = 4, livrées = 4.
                    assertThat(s.missionsTotal()).isEqualTo(4);
                    assertThat(s.missionsParStatut()).containsEntry("LIVREE", 4L);
                    assertThat(s.livrees()).isEqualTo(4);
                    assertThat(s.enCours()).isZero();
                    assertThat(s.enEchec()).isZero();
                    assertThat(s.delaiMoyenMinutes()).isEqualTo(42);
                    assertThat(s.livreursActifs()).isEqualTo(3);
                    assertThat(s.partenairesActifs()).isEqualTo(2);
                    assertThat(s.reglementsAReglerNombre()).isEqualTo(4);
                    assertThat(s.montantAReglerParDevise()).containsEntry("XOF", 15000L);
                    assertThat(s.fenetreJours()).isEqualTo(30);
                    assertThat(s.missionsCreeesParJour()).hasSize(1);
                    assertThat(s.missionsCreeesParJour().get(0).jour()).isEqualTo(jour);
                    assertThat(s.missionsLivreesParJour()).hasSize(1);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("une base vide rend des zéros, pas une erreur (branches null)")
    void baseVide() {
        lignesRendent(ligne(null, null, null, null, null, null, null, null));

        StepVerifier.create(service.tableauDeBord(7))
                .assertNext(s -> {
                    assertThat(s.delaiMoyenMinutes()).isZero();
                    assertThat(s.livreursActifs()).isZero();
                    assertThat(s.partenairesActifs()).isZero();
                    assertThat(s.fenetreJours()).isEqualTo(7);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("somme regroupe les familles de statuts, un statut absent valant 0")
    void regroupementDesFamilles() {
        Map<String, Long> parStatut = Map.of(
                "CREEE", 1L,
                "AFFECTEE", 2L,
                "EN_LIVRAISON", 3L,
                "LIVREE", 4L,
                "CLOTUREE", 5L,
                "ANNULEE", 6L);

        assertThat(StatistiquesLivraisonService.somme(parStatut, "LIVREE", "CLOTUREE")).isEqualTo(9);
        assertThat(StatistiquesLivraisonService.somme(parStatut, "AFFECTEE", "COLLECTEE", "EN_LIVRAISON"))
                .isEqualTo(5); // COLLECTEE absent = 0
        assertThat(StatistiquesLivraisonService.somme(parStatut, "ECHOUEE", "ANNULEE", "RETOUR"))
                .isEqualTo(6); // ECHOUEE et RETOUR absents = 0
    }

    // ------------------------------------------------------------- helpers

    private static Row ligne(String statut, Long n, Long minutes, Long livreurs, Long partenaires,
                             String devise, Long montant, LocalDate jour) {
        Row row = mock(Row.class);
        when(row.get("statut", String.class)).thenReturn(statut);
        when(row.get("n", Long.class)).thenReturn(n);
        when(row.get("minutes", Long.class)).thenReturn(minutes);
        when(row.get("livreurs", Long.class)).thenReturn(livreurs);
        when(row.get("partenaires", Long.class)).thenReturn(partenaires);
        when(row.get("devise", String.class)).thenReturn(devise);
        when(row.get("montant", Long.class)).thenReturn(montant);
        when(row.get("jour", LocalDate.class)).thenReturn(jour);
        return row;
    }
}
