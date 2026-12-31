package com.restart.market_service.service;

import com.restart.market_service.dto.response.StatistiquesBoutique;
import com.restart.market_service.dto.response.StatistiquesBoutique.PointParJour;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Agrège les chiffres du tableau de bord d'UN vendeur, pour SA boutique.
 *
 * <p>La boutique est résolue par {@link IBoutiqueService#mienne(String)} depuis
 * le sujet du jeton — même porte que le reste de l'espace vendeur, même 404 si
 * l'appelant n'a pas de boutique. On ne prend jamais d'identifiant de boutique
 * en paramètre : un vendeur ne lit QUE ses propres chiffres (anti-IDOR).
 *
 * <p>Agrégation à la requête ({@code COUNT ... FILTER}, {@code SUM},
 * {@code AVG}, {@code GROUP BY}), sans magasin d'historique. {@code DatabaseClient}
 * parce que la synthèse mêle décomptes et série.
 */
@Service
@RequiredArgsConstructor
public class StatistiquesBoutiqueService {

    private final DatabaseClient db;
    private final IBoutiqueService boutiques;

    private static final String PRODUITS = """
            SELECT COUNT(*) AS total,
                   COUNT(*) FILTER (WHERE statut_moderation = 'APPROUVE') AS approuves,
                   COUNT(*) FILTER (WHERE statut_moderation = 'EN_ATTENTE') AS en_moderation,
                   COUNT(*) FILTER (WHERE statut_moderation = 'REJETE') AS rejetes,
                   COUNT(*) FILTER (WHERE actif = TRUE) AS actifs,
                   COUNT(*) FILTER (WHERE actif = FALSE) AS inactifs
            FROM produit
            WHERE boutique_id = :boutique
            """;

    private static final String STOCK = """
            SELECT COALESCE(SUM(v.stock), 0) AS stock_total,
                   COUNT(*) FILTER (WHERE v.stock = 0 AND v.actif = TRUE) AS rupture
            FROM produit_variante v
            JOIN produit p ON p.id = v.produit_id
            WHERE p.boutique_id = :boutique
            """;

    private static final String AVIS = """
            SELECT COUNT(*) AS total,
                   COUNT(*) FILTER (WHERE a.statut_moderation = 'EN_ATTENTE') AS en_moderation,
                   COALESCE(AVG(a.note) FILTER (WHERE a.statut_moderation = 'APPROUVE'), 0) AS note_moyenne
            FROM avis a
            JOIN produit p ON p.id = a.produit_id
            WHERE p.boutique_id = :boutique
            """;

    private static final String PRODUITS_PAR_JOUR = """
            SELECT CAST(date_trunc('day', created_at) AS date) AS jour, COUNT(*) AS n
            FROM produit
            WHERE boutique_id = :boutique AND created_at >= :depuis
            GROUP BY 1
            ORDER BY 1
            """;

    /** Résout la boutique de l'appelant, puis agrège ses chiffres. */
    public Mono<StatistiquesBoutique> pourLeVendeur(String authUserId, int fenetreJours) {
        return boutiques.mienne(authUserId)
                .flatMap(boutique -> agreger(boutique.id(), fenetreJours));
    }

    private Mono<StatistiquesBoutique> agreger(UUID boutiqueId, int fenetreJours) {
        LocalDateTime depuis = LocalDateTime.now().minusDays(fenetreJours);

        Mono<long[]> produits = db.sql(PRODUITS)
                .bind("boutique", boutiqueId)
                .map((row, meta) -> new long[] {
                        nombre(row.get("total", Long.class)),
                        nombre(row.get("approuves", Long.class)),
                        nombre(row.get("en_moderation", Long.class)),
                        nombre(row.get("rejetes", Long.class)),
                        nombre(row.get("actifs", Long.class)),
                        nombre(row.get("inactifs", Long.class)),
                })
                .one();

        Mono<long[]> stock = db.sql(STOCK)
                .bind("boutique", boutiqueId)
                .map((row, meta) -> new long[] {
                        nombre(row.get("stock_total", Long.class)),
                        nombre(row.get("rupture", Long.class)),
                })
                .one();

        Mono<Object[]> avis = db.sql(AVIS)
                .bind("boutique", boutiqueId)
                .map((row, meta) -> new Object[] {
                        nombre(row.get("total", Long.class)),
                        nombre(row.get("en_moderation", Long.class)),
                        moyenne(row.get("note_moyenne", BigDecimal.class)),
                })
                .one();

        Mono<List<PointParJour>> parJour = db.sql(PRODUITS_PAR_JOUR)
                .bind("boutique", boutiqueId)
                .bind("depuis", depuis)
                .map((row, meta) -> new PointParJour(
                        row.get("jour", LocalDate.class),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectList();

        return Mono.zip(produits, stock, avis, parJour).map(t -> {
            long[] p = t.getT1();
            long[] s = t.getT2();
            Object[] a = t.getT3();
            return new StatistiquesBoutique(
                    p[0], p[1], p[2], p[3], p[4], p[5],
                    s[0], s[1],
                    (long) a[0], (long) a[1], (double) a[2],
                    fenetreJours, t.getT4());
        });
    }

    private static long nombre(Long valeur) {
        return valeur == null ? 0L : valeur;
    }

    private static double moyenne(BigDecimal valeur) {
        return valeur == null ? 0d : valeur.doubleValue();
    }
}
