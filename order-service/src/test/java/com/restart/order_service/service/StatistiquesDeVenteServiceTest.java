package com.restart.order_service.service;

import com.restart.order_service.dto.response.StatistiquesDeVente;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L'agregation des VENTES d'une boutique, lue a la requete sur {@code commande}
 * et {@code commande_ligne}.
 *
 * <p>Le {@link DatabaseClient} est entierement simule : pour chaque requete SQL
 * distincte (reconnue a un fragment caracteristique), on fournit des lignes
 * factices et on laisse le service appliquer sa fonction de mapping
 * {@code (row, meta) -> ...}. C'est elle qu'on veut couvrir, pas le pilote
 * R2DBC. On verifie ensuite que l'assemblage final (synthese, courbes,
 * classements, ventilations, panier moyen, part promo) est correct.
 */
@DisplayName("StatistiquesDeVenteService")
class StatistiquesDeVenteServiceTest {

    private DatabaseClient db;
    private StatistiquesDeVenteService service;

    private static final UUID BOUTIQUE = UUID.randomUUID();
    private static final UUID P1 = UUID.randomUUID();
    private static final UUID P2 = UUID.randomUUID();
    private static final UUID P3 = UUID.randomUUID();
    private static final UUID P4 = UUID.randomUUID();

    @BeforeEach
    void preparer() {
        db = mock(DatabaseClient.class);
        service = new StatistiquesDeVenteService(db);
    }

    /* ---------------------------------------------------------------------
       Outillage : un GenericExecuteSpec qui applique vraiment le mapping.
       --------------------------------------------------------------------- */

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static DatabaseClient.GenericExecuteSpec specPour(List<Row> lignes) {
        DatabaseClient.GenericExecuteSpec spec = mock(DatabaseClient.GenericExecuteSpec.class);
        when(spec.bind(anyString(), any())).thenReturn(spec);
        when(spec.map(any(BiFunction.class))).thenAnswer(inv -> {
            BiFunction<Row, RowMetadata, Object> fn = inv.getArgument(0);
            List<Object> mappees = new ArrayList<>();
            for (Row r : lignes) {
                mappees.add(fn.apply(r, null));
            }
            RowsFetchSpec rfs = mock(RowsFetchSpec.class);
            when(rfs.one()).thenReturn(mappees.isEmpty() ? Mono.empty() : Mono.just(mappees.get(0)));
            when(rfs.all()).thenReturn(Flux.fromIterable(mappees));
            return rfs;
        });
        return spec;
    }

    /** Branche chaque requete (reconnue a un fragment) sur son jeu de lignes. */
    private void brancher(List<Row> synthese, List<Row> parJour, List<Row> produits,
                          List<Row> produitsDuMois, List<Row> parPays, List<Row> parCanal,
                          List<Row> promoVsSans) {
        // Les specs sont construites AVANT les stubbings de db.sql(...) : faire un
        // when(...) a l'interieur d'un autre when(...) laisse un stubbing inacheve.
        DatabaseClient.GenericExecuteSpec specSynthese = specPour(synthese);
        DatabaseClient.GenericExecuteSpec specParJour = specPour(parJour);
        DatabaseClient.GenericExecuteSpec specProduits = specPour(produits);
        DatabaseClient.GenericExecuteSpec specMois = specPour(produitsDuMois);
        DatabaseClient.GenericExecuteSpec specPays = specPour(parPays);
        DatabaseClient.GenericExecuteSpec specCanal = specPour(parCanal);
        DatabaseClient.GenericExecuteSpec specPromo = specPour(promoVsSans);

        when(db.sql(argThat((String s) -> s != null
                && s.contains("COUNT(*) AS n,") && !s.contains("GROUP BY"))))
                .thenReturn(specSynthese);
        when(db.sql(argThat((String s) -> s != null && s.contains("date_trunc('day'"))))
                .thenReturn(specParJour);
        when(db.sql(argThat((String s) -> s != null && s.contains("unites_promo"))))
                .thenReturn(specProduits);
        when(db.sql(argThat((String s) -> s != null && s.contains("date_trunc('month'"))))
                .thenReturn(specMois);
        when(db.sql(argThat((String s) -> s != null && s.contains("COALESCE(c.pays"))))
                .thenReturn(specPays);
        when(db.sql(argThat((String s) -> s != null && s.contains("cl.canal AS cle"))))
                .thenReturn(specCanal);
        when(db.sql(argThat((String s) -> s != null && s.contains("CASE WHEN cl.sous_promotion"))))
                .thenReturn(specPromo);
    }

    private static Row syntheseRow(Long n, Long ca) {
        Row r = mock(Row.class);
        when(r.get("n", Long.class)).thenReturn(n);
        when(r.get("ca", Long.class)).thenReturn(ca);
        return r;
    }

    private static Row jourRow(LocalDate jour, Long n, Long ca) {
        Row r = mock(Row.class);
        when(r.get("jour", LocalDate.class)).thenReturn(jour);
        when(r.get("n", Long.class)).thenReturn(n);
        when(r.get("ca", Long.class)).thenReturn(ca);
        return r;
    }

    private static Row produitRow(UUID pid, String nom, Long unites, Long ca,
                                  Long unitesPromo, Long caPromo) {
        Row r = mock(Row.class);
        when(r.get("pid", UUID.class)).thenReturn(pid);
        when(r.get("nom", String.class)).thenReturn(nom);
        when(r.get("unites", Long.class)).thenReturn(unites);
        when(r.get("ca", Long.class)).thenReturn(ca);
        when(r.get("unites_promo", Long.class)).thenReturn(unitesPromo);
        when(r.get("ca_promo", Long.class)).thenReturn(caPromo);
        return r;
    }

    private static Row moisRow(UUID pid, String nom, Long unites, Long ca) {
        Row r = mock(Row.class);
        when(r.get("pid", UUID.class)).thenReturn(pid);
        when(r.get("nom", String.class)).thenReturn(nom);
        when(r.get("unites", Long.class)).thenReturn(unites);
        when(r.get("ca", Long.class)).thenReturn(ca);
        return r;
    }

    private static Row partRow(String cle, Long unites, Long ca) {
        Row r = mock(Row.class);
        when(r.get("cle", String.class)).thenReturn(cle);
        when(r.get("unites", Long.class)).thenReturn(unites);
        when(r.get("ca", Long.class)).thenReturn(ca);
        return r;
    }

    /* ---------------------------------------------------------------------
       Tests
       --------------------------------------------------------------------- */

    @Test
    @DisplayName("assemble la synthese, les courbes, les classements et les ventilations")
    void agregationComplete() {
        LocalDate j1 = LocalDate.now().minusDays(1);
        LocalDate j2 = LocalDate.now();

        brancher(
                List.of(syntheseRow(3L, 3_000L)),
                List.of(jourRow(j1, 1L, 1_000L), jourRow(j2, 2L, 2_000L)),
                List.of(
                        produitRow(P1, "Riz", 5L, 2_000L, 5L, 1_000L),   // sous promo
                        produitRow(P2, "Mil", 8L, 1_500L, 0L, 0L)),      // plein tarif
                List.of(
                        moisRow(P3, "Sucre", null, 500L),                // unites null -> 0 (nombre)
                        moisRow(P4, "The", 20L, 100L)),
                List.of(partRow("ML", 10L, 3_000L)),
                List.of(partRow("DETAIL", 13L, 3_500L)),
                List.of(partRow("PROMO", 5L, 1_000L), partRow("PLEIN", 8L, 1_500L)));

        StepVerifier.create(service.pourLaBoutique(BOUTIQUE, 30))
                .assertNext(st -> {
                    assertThat(st.fenetreJours()).isEqualTo(30);
                    assertThat(st.chiffreAffaires()).isEqualTo(3_000L);
                    assertThat(st.commandes()).isEqualTo(3L);
                    assertThat(st.unitesVendues()).isEqualTo(13L);        // 5 + 8
                    assertThat(st.panierMoyen()).isEqualTo(1_000L);       // 3000 / 3

                    // Courbes separees : deux jours chacune.
                    assertThat(st.commandesParJour()).hasSize(2);
                    assertThat(st.caParJour()).hasSize(2);
                    assertThat(st.commandesParJour().get(0).jour()).isEqualTo(j1);
                    assertThat(st.commandesParJour().get(0).valeur()).isEqualTo(1L);
                    assertThat(st.caParJour().get(1).valeur()).isEqualTo(2_000L);

                    // Top par unites : P2 (8) devant P1 (5).
                    assertThat(st.topParUnites()).extracting(StatistiquesDeVente.ProduitVendu::produitId)
                            .containsExactly(P2, P1);
                    // Top par CA : P1 (2000) devant P2 (1500).
                    assertThat(st.topParCA()).extracting(StatistiquesDeVente.ProduitVendu::produitId)
                            .containsExactly(P1, P2);

                    // Sous promotion : seul P1 (unitesPromo > 0).
                    assertThat(st.topSousPromotion()).hasSize(1);
                    assertThat(st.topSousPromotion().get(0).produitId()).isEqualTo(P1);
                    assertThat(st.topSousPromotion().get(0).unites()).isEqualTo(5L);
                    assertThat(st.topSousPromotion().get(0).chiffreAffaires()).isEqualTo(1_000L);

                    // Produits du mois : trie par unites desc, P4 (20) devant P3 (0, car null).
                    assertThat(st.produitsDuMois()).extracting(StatistiquesDeVente.ProduitVendu::produitId)
                            .containsExactly(P4, P3);
                    assertThat(st.produitsDuMois().get(1).unites()).isEqualTo(0L); // nombre(null)

                    // Ventilations.
                    assertThat(st.parPays()).singleElement()
                            .satisfies(p -> assertThat(p.cle()).isEqualTo("ML"));
                    assertThat(st.parCanal()).singleElement()
                            .satisfies(p -> assertThat(p.cle()).isEqualTo("DETAIL"));
                    assertThat(st.promoVsSans()).hasSize(2);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("sans aucune vente : tout a zero, aucune ligne")
    void aucuneVente() {
        brancher(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

        StepVerifier.create(service.pourLaBoutique(BOUTIQUE, 7))
                .assertNext(st -> {
                    assertThat(st.fenetreJours()).isEqualTo(7);
                    assertThat(st.chiffreAffaires()).isZero();      // defaultIfEmpty {0,0}
                    assertThat(st.commandes()).isZero();
                    assertThat(st.unitesVendues()).isZero();
                    assertThat(st.panierMoyen()).isZero();          // commandes == 0 -> 0
                    assertThat(st.caParJour()).isEmpty();
                    assertThat(st.commandesParJour()).isEmpty();
                    assertThat(st.topParUnites()).isEmpty();
                    assertThat(st.topParCA()).isEmpty();
                    assertThat(st.topSousPromotion()).isEmpty();
                    assertThat(st.produitsDuMois()).isEmpty();
                    assertThat(st.parPays()).isEmpty();
                    assertThat(st.parCanal()).isEmpty();
                    assertThat(st.promoVsSans()).isEmpty();
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("la synthese tolere des sommes nulles (COALESCE absent -> nombre(null)=0)")
    void syntheseNulle() {
        // Une ligne de synthese presente mais a colonnes nulles : nombre(null) -> 0.
        brancher(
                List.of(syntheseRow(null, null)),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

        StepVerifier.create(service.pourLaBoutique(BOUTIQUE, 90))
                .assertNext(st -> {
                    assertThat(st.commandes()).isZero();
                    assertThat(st.chiffreAffaires()).isZero();
                    assertThat(st.panierMoyen()).isZero();
                })
                .verifyComplete();
    }
}
