package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.response.StatistiquesLivraison;
import com.restart.delivery_service.dto.response.StatistiquesLivraison.PointParJour;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agrège le tableau de bord du module de livraison depuis {@code delivery} et
 * {@code reglement_ligne}.
 *
 * <p>Agrégation à la requête ({@code GROUP BY}, {@code COUNT}, {@code AVG}), sans
 * magasin d'historique : la source EST la table. {@code DatabaseClient} parce que
 * la synthèse mêle décomptes, moyenne et séries — tout en R2DBC non bloquant.
 */
@Service
public class StatistiquesLivraisonService {

    private final DatabaseClient db;

    public StatistiquesLivraisonService(DatabaseClient db) {
        this.db = db;
    }

    private static final String PAR_STATUT =
            "SELECT statut, COUNT(*) AS n FROM delivery GROUP BY statut";

    // Délai moyen création → remise, en minutes, sur la fenêtre. Fenêtre sur la
    // DATE DE CRÉATION pour que la moyenne reflète les missions récentes.
    private static final String DELAI_MOYEN = """
            SELECT CAST(COALESCE(AVG(EXTRACT(EPOCH FROM (livree_le - created_at)) / 60.0), 0) AS BIGINT) AS minutes
            FROM delivery
            WHERE livree_le IS NOT NULL AND created_at >= :depuis
            """;

    // Charge instantanée : qui porte une mission EN VOL en ce moment.
    private static final String CHARGE = """
            SELECT COUNT(DISTINCT livreur_id) AS livreurs,
                   COUNT(DISTINCT partenaire_id) AS partenaires
            FROM delivery
            WHERE statut IN ('AFFECTEE', 'COLLECTEE', 'EN_LIVRAISON')
            """;

    // Dette de règlement en attente, par devise (jamais sommée entre devises).
    private static final String REGLEMENTS_PAR_DEVISE = """
            SELECT devise, COUNT(*) AS n, COALESCE(SUM(montant_net), 0) AS montant
            FROM reglement_ligne
            WHERE statut = 'A_REGLER'
            GROUP BY devise
            """;

    private static final String CREEES_PAR_JOUR = """
            SELECT CAST(date_trunc('day', created_at) AS date) AS jour, COUNT(*) AS n
            FROM delivery
            WHERE created_at >= :depuis
            GROUP BY 1
            ORDER BY 1
            """;

    private static final String LIVREES_PAR_JOUR = """
            SELECT CAST(date_trunc('day', livree_le) AS date) AS jour, COUNT(*) AS n
            FROM delivery
            WHERE livree_le >= :depuis
            GROUP BY 1
            ORDER BY 1
            """;

    /** Une ligne de la dette par devise : devise, nombre de lignes, montant net cumulé. */
    private record LigneDevise(String devise, long nombre, long montant) {
    }

    public Mono<StatistiquesLivraison> tableauDeBord(int fenetreJours) {
        LocalDateTime depuis = LocalDateTime.now().minusDays(fenetreJours);

        Mono<Map<String, Long>> parStatut = db.sql(PAR_STATUT)
                .map((row, meta) -> Map.entry(
                        String.valueOf(row.get("statut", String.class)),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectMap(Map.Entry::getKey, Map.Entry::getValue, LinkedHashMap::new);

        Mono<Long> delai = db.sql(DELAI_MOYEN)
                .bind("depuis", depuis)
                .map((row, meta) -> nombre(row.get("minutes", Long.class)))
                .one();

        Mono<long[]> charge = db.sql(CHARGE)
                .map((row, meta) -> new long[] {
                        nombre(row.get("livreurs", Long.class)),
                        nombre(row.get("partenaires", Long.class)),
                })
                .one();

        Mono<List<LigneDevise>> reglements = db.sql(REGLEMENTS_PAR_DEVISE)
                .map((row, meta) -> new LigneDevise(
                        String.valueOf(row.get("devise", String.class)),
                        nombre(row.get("n", Long.class)),
                        nombre(row.get("montant", Long.class))))
                .all()
                .collectList();

        Mono<List<PointParJour>> creeesParJour = db.sql(CREEES_PAR_JOUR)
                .bind("depuis", depuis)
                .map((row, meta) -> new PointParJour(
                        row.get("jour", LocalDate.class),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectList();

        Mono<List<PointParJour>> livreesParJour = db.sql(LIVREES_PAR_JOUR)
                .bind("depuis", depuis)
                .map((row, meta) -> new PointParJour(
                        row.get("jour", LocalDate.class),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectList();

        return Mono.zip(parStatut, delai, charge, reglements, creeesParJour, livreesParJour)
                .map(t -> {
                    Map<String, Long> statuts = t.getT1();
                    long[] c = t.getT3();
                    List<LigneDevise> dette = t.getT4();

                    long total = statuts.values().stream().mapToLong(Long::longValue).sum();
                    long livrees = somme(statuts, "LIVREE", "CLOTUREE");
                    long enCours = somme(statuts, "AFFECTEE", "COLLECTEE", "EN_LIVRAISON");
                    long enEchec = somme(statuts, "ECHOUEE", "ANNULEE", "RETOUR");

                    long reglementsNombre = dette.stream().mapToLong(LigneDevise::nombre).sum();
                    Map<String, Long> montantParDevise = new LinkedHashMap<>();
                    for (LigneDevise ligne : dette) {
                        montantParDevise.put(ligne.devise(), ligne.montant());
                    }

                    return new StatistiquesLivraison(
                            total, statuts, livrees, enCours, enEchec,
                            t.getT2(), c[0], c[1],
                            reglementsNombre, montantParDevise,
                            fenetreJours, t.getT5(), t.getT6());
                });
    }

    /** Somme des décomptes d'une famille de statuts (0 pour un statut absent). Visible pour test. */
    static long somme(Map<String, Long> parStatut, String... statuts) {
        long total = 0L;
        for (String s : statuts) {
            total += parStatut.getOrDefault(s, 0L);
        }
        return total;
    }

    private static long nombre(Long valeur) {
        return valeur == null ? 0L : valeur;
    }
}
