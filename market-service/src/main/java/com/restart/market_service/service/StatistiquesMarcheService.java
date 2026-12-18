package com.restart.market_service.service;

import com.restart.market_service.dto.response.StatistiquesMarche;
import com.restart.market_service.dto.response.StatistiquesMarche.PointParJour;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agrège les chiffres « boutiques » du tableau de bord depuis les tables
 * {@code boutique}, {@code produit} et {@code avis}.
 *
 * <p>Agrégation à la requête ({@code COUNT ... FILTER}, {@code GROUP BY}), sans
 * magasin d'historique : la source EST la table. {@code DatabaseClient} parce
 * que la synthèse mêle décomptes et séries.
 */
@Service
@RequiredArgsConstructor
public class StatistiquesMarcheService {

    private final DatabaseClient db;

    private static final String BOUTIQUES_PAR_STATUT =
            "SELECT statut, COUNT(*) AS n FROM boutique GROUP BY statut ORDER BY n DESC";

    private static final String PRODUITS = """
            SELECT COUNT(*) AS total,
                   COUNT(*) FILTER (WHERE statut_moderation = 'EN_ATTENTE') AS en_moderation
            FROM produit
            """;

    private static final String AVIS = """
            SELECT COUNT(*) AS total,
                   COUNT(*) FILTER (WHERE statut_moderation = 'EN_ATTENTE') AS en_moderation
            FROM avis
            """;

    private static final String BOUTIQUES_PAR_JOUR = """
            SELECT CAST(date_trunc('day', created_at) AS date) AS jour, COUNT(*) AS n
            FROM boutique
            WHERE created_at >= :depuis
            GROUP BY 1
            ORDER BY 1
            """;

    public Mono<StatistiquesMarche> marche(int fenetreJours) {
        LocalDateTime depuis = LocalDateTime.now().minusDays(fenetreJours);

        Mono<Map<String, Long>> boutiquesParStatut = db.sql(BOUTIQUES_PAR_STATUT)
                .map((row, meta) -> Map.entry(
                        String.valueOf(row.get("statut", String.class)),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectMap(Map.Entry::getKey, Map.Entry::getValue, LinkedHashMap::new);

        Mono<long[]> produits = db.sql(PRODUITS)
                .map((row, meta) -> new long[] {
                        nombre(row.get("total", Long.class)),
                        nombre(row.get("en_moderation", Long.class)),
                })
                .one();

        Mono<long[]> avis = db.sql(AVIS)
                .map((row, meta) -> new long[] {
                        nombre(row.get("total", Long.class)),
                        nombre(row.get("en_moderation", Long.class)),
                })
                .one();

        Mono<List<PointParJour>> parJour = db.sql(BOUTIQUES_PAR_JOUR)
                .bind("depuis", depuis)
                .map((row, meta) -> new PointParJour(
                        row.get("jour", LocalDate.class),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectList();

        return Mono.zip(boutiquesParStatut, produits, avis, parJour).map(t -> {
            Map<String, Long> parStatut = t.getT1();
            long boutiquesTotal = parStatut.values().stream().mapToLong(Long::longValue).sum();
            long boutiquesEnAttente = parStatut.getOrDefault("EN_ATTENTE", 0L);
            long[] p = t.getT2();
            long[] a = t.getT3();
            return new StatistiquesMarche(
                    boutiquesTotal, boutiquesEnAttente,
                    p[0], p[1], a[0], a[1],
                    fenetreJours, parStatut, t.getT4());
        });
    }

    private static long nombre(Long valeur) {
        return valeur == null ? 0L : valeur;
    }
}
