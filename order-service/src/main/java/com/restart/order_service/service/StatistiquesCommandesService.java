package com.restart.order_service.service;

import com.restart.order_service.dto.response.StatistiquesCommandes;
import com.restart.order_service.dto.response.StatistiquesCommandes.PointParJour;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agrège les chiffres « commandes et ventes » du tableau de bord depuis la
 * table {@code commande}.
 *
 * <h2>Agrégation à la requête, pas un magasin d'historique</h2>
 *
 * {@code COUNT}, {@code SUM} et {@code GROUP BY} sur la table elle-même, à
 * chaque appel. La source EST la table : aucun compteur à tenir à jour, aucune
 * divergence possible. Les montants {@code SUM(montant_articles)} sont castés en
 * {@code bigint} pour revenir en {@code Long} côté Java — PostgreSQL promeut une
 * somme d'entiers en {@code numeric}.
 *
 * <p>{@code DatabaseClient} et non un dépôt : la synthèse mêle des décomptes et
 * des sommes dans une seule ligne, qu'un dépôt projetterait mal.
 */
@Service
@RequiredArgsConstructor
public class StatistiquesCommandesService {

    private final DatabaseClient db;

    private static final String SYNTHESE = """
            SELECT
              COUNT(*)                                                          AS total,
              COUNT(*) FILTER (WHERE statut = 'A_PAYER')                        AS en_attente,
              COUNT(*) FILTER (WHERE statut IN ('LIVREE', 'CLOTUREE'))          AS livrees,
              COALESCE(SUM(montant_articles) FILTER (WHERE statut IN ('LIVREE', 'CLOTUREE')), 0)::bigint AS ca_livre
            FROM commande
            """;

    private static final String PAR_STATUT =
            "SELECT statut, COUNT(*) AS n FROM commande GROUP BY statut ORDER BY n DESC";

    private static final String PAR_JOUR = """
            SELECT CAST(date_trunc('day', created_at) AS date) AS jour,
                   COUNT(*)                          AS n,
                   COALESCE(SUM(montant_articles), 0)::bigint AS ca
            FROM commande
            WHERE created_at >= :depuis
            GROUP BY 1
            ORDER BY 1
            """;

    public Mono<StatistiquesCommandes> commandes(int fenetreJours) {
        LocalDateTime depuis = LocalDateTime.now().minusDays(fenetreJours);

        Mono<long[]> synthese = db.sql(SYNTHESE)
                .map((row, meta) -> new long[] {
                        nombre(row.get("total", Long.class)),
                        nombre(row.get("en_attente", Long.class)),
                        nombre(row.get("livrees", Long.class)),
                        nombre(row.get("ca_livre", Long.class)),
                })
                .one();

        Mono<Map<String, Long>> parStatut = db.sql(PAR_STATUT)
                .map((row, meta) -> Map.entry(
                        String.valueOf(row.get("statut", String.class)),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectMap(Map.Entry::getKey, Map.Entry::getValue, LinkedHashMap::new);

        Mono<List<PointParJour>[]> series = db.sql(PAR_JOUR)
                .bind("depuis", depuis)
                .map((row, meta) -> new PointParJour[] {
                        new PointParJour(row.get("jour", LocalDate.class), nombre(row.get("n", Long.class))),
                        new PointParJour(row.get("jour", LocalDate.class), nombre(row.get("ca", Long.class))),
                })
                .all()
                .collectList()
                .map(StatistiquesCommandesService::separer);

        return Mono.zip(synthese, parStatut, series).map(t -> {
            long[] s = t.getT1();
            long total = s[0];
            long enAttente = s[1];
            long livrees = s[2];
            long caLivre = s[3];
            long panierMoyen = livrees > 0 ? caLivre / livrees : 0;
            List<PointParJour>[] deux = t.getT3();
            return new StatistiquesCommandes(
                    total, enAttente, caLivre, panierMoyen, livrees,
                    fenetreJours, t.getT2(), deux[0], deux[1]);
        });
    }

    /** Sépare les paires (commandes, CA) d'un même jour en deux séries. */
    @SuppressWarnings("unchecked")
    private static List<PointParJour>[] separer(List<PointParJour[]> paires) {
        List<PointParJour> commandes = new ArrayList<>();
        List<PointParJour> ca = new ArrayList<>();
        for (PointParJour[] paire : paires) {
            commandes.add(paire[0]);
            ca.add(paire[1]);
        }
        return new List[] {commandes, ca};
    }

    private static long nombre(Long valeur) {
        return valeur == null ? 0L : valeur;
    }
}
