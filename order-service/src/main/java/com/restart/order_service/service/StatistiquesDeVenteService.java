package com.restart.order_service.service;

import com.restart.order_service.dto.response.StatistiquesDeVente;
import com.restart.order_service.dto.response.StatistiquesDeVente.Part;
import com.restart.order_service.dto.response.StatistiquesDeVente.PointParJour;
import com.restart.order_service.dto.response.StatistiquesDeVente.ProduitVendu;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Agrege les VENTES d'une boutique depuis {@code commande} et
 * {@code commande_ligne}, a la requete.
 *
 * <h2>Agregation a la requete, pas un magasin</h2>
 *
 * {@code COUNT}/{@code SUM}/{@code GROUP BY} sur les tables elles-memes, a
 * chaque appel : la source EST la table, aucun compteur a tenir, aucune
 * divergence. Les sommes sont castees {@code ::bigint} pour revenir en
 * {@code Long} (PostgreSQL promeut une somme d'entiers en {@code numeric}).
 *
 * <h2>Deux granularites</h2>
 *
 * Le chiffre d'affaires NET et le nombre de commandes se lisent sur
 * {@code commande} (une ligne par commande) : les joindre aux lignes les
 * multiplierait. Les unites, les meilleures ventes et les ventilations
 * (pays / canal / promo) se lisent sur {@code commande_ligne} jointe a sa
 * commande pour le filtre boutique/fenetre/statut.
 *
 * <h2>Ce qui compte comme une vente</h2>
 *
 * Les commandes encaissees : payees et au-dela, hors annulees et rembourses.
 * Une commande {@code A_PAYER} n'est pas une vente ; une {@code REMBOURSEE} ne
 * l'est plus.
 */
@Service
@RequiredArgsConstructor
public class StatistiquesDeVenteService {

    private final DatabaseClient db;

    /** Le plafond d'un classement : assez pour une courbe lisible, pas plus. */
    private static final int LIMITE = 10;

    /** Les statuts qui comptent comme une vente encaissee. */
    private static final String VENTES =
            "statut IN ('PAYEE','PREPAREE','EXPEDIEE','LIVREE','CLOTUREE','RETOUR_EN_COURS')";

    private static final String SYNTHESE = """
            SELECT COUNT(*) AS n,
                   COALESCE(SUM(montant_du_a_la_boutique), 0)::bigint AS ca
            FROM commande
            WHERE boutique_id = :boutiqueId AND %s AND created_at >= :depuis
            """.formatted(VENTES);

    private static final String PAR_JOUR = """
            SELECT CAST(date_trunc('day', created_at) AS date) AS jour,
                   COUNT(*)                                   AS n,
                   COALESCE(SUM(montant_du_a_la_boutique), 0)::bigint AS ca
            FROM commande
            WHERE boutique_id = :boutiqueId AND %s AND created_at >= :depuis
            GROUP BY 1
            ORDER BY 1
            """.formatted(VENTES);

    private static final String PRODUITS = """
            SELECT cl.produit_id AS pid,
                   MIN(cl.nom_produit) AS nom,
                   COALESCE(SUM(cl.quantite), 0)::bigint      AS unites,
                   COALESCE(SUM(cl.montant_ligne), 0)::bigint AS ca,
                   COALESCE(SUM(cl.quantite) FILTER (WHERE cl.sous_promotion), 0)::bigint      AS unites_promo,
                   COALESCE(SUM(cl.montant_ligne) FILTER (WHERE cl.sous_promotion), 0)::bigint AS ca_promo
            FROM commande_ligne cl JOIN commande c ON cl.commande_id = c.id
            WHERE c.boutique_id = :boutiqueId AND c.%s AND c.created_at >= :depuis
            GROUP BY cl.produit_id
            """.formatted(VENTES);

    private static final String PRODUITS_DU_MOIS = """
            SELECT cl.produit_id AS pid,
                   MIN(cl.nom_produit) AS nom,
                   COALESCE(SUM(cl.quantite), 0)::bigint      AS unites,
                   COALESCE(SUM(cl.montant_ligne), 0)::bigint AS ca
            FROM commande_ligne cl JOIN commande c ON cl.commande_id = c.id
            WHERE c.boutique_id = :boutiqueId AND c.%s
              AND date_trunc('month', c.created_at) = date_trunc('month', CURRENT_DATE)
            GROUP BY cl.produit_id
            """.formatted(VENTES);

    private static final String PAR_PAYS = """
            SELECT COALESCE(c.pays, '?') AS cle,
                   COALESCE(SUM(cl.quantite), 0)::bigint      AS unites,
                   COALESCE(SUM(cl.montant_ligne), 0)::bigint AS ca
            FROM commande_ligne cl JOIN commande c ON cl.commande_id = c.id
            WHERE c.boutique_id = :boutiqueId AND c.%s AND c.created_at >= :depuis
            GROUP BY c.pays
            ORDER BY unites DESC
            """.formatted(VENTES);

    private static final String PAR_CANAL = """
            SELECT cl.canal AS cle,
                   COALESCE(SUM(cl.quantite), 0)::bigint      AS unites,
                   COALESCE(SUM(cl.montant_ligne), 0)::bigint AS ca
            FROM commande_ligne cl JOIN commande c ON cl.commande_id = c.id
            WHERE c.boutique_id = :boutiqueId AND c.%s AND c.created_at >= :depuis
            GROUP BY cl.canal
            ORDER BY unites DESC
            """.formatted(VENTES);

    private static final String PROMO_VS_SANS = """
            SELECT CASE WHEN cl.sous_promotion THEN 'PROMO' ELSE 'PLEIN' END AS cle,
                   COALESCE(SUM(cl.quantite), 0)::bigint      AS unites,
                   COALESCE(SUM(cl.montant_ligne), 0)::bigint AS ca
            FROM commande_ligne cl JOIN commande c ON cl.commande_id = c.id
            WHERE c.boutique_id = :boutiqueId AND c.%s AND c.created_at >= :depuis
            GROUP BY 1
            ORDER BY unites DESC
            """.formatted(VENTES);

    /** Une ligne du classement produit, avec sa part promo. */
    private record LigneProduit(UUID pid, String nom, long unites, long ca,
                                long unitesPromo, long caPromo) {
    }

    public Mono<StatistiquesDeVente> pourLaBoutique(UUID boutiqueId, int fenetreJours) {
        LocalDateTime depuis = LocalDateTime.now().minusDays(fenetreJours);

        Mono<long[]> synthese = db.sql(SYNTHESE)
                .bind("boutiqueId", boutiqueId).bind("depuis", depuis)
                .map((row, meta) -> new long[] {
                        nombre(row.get("n", Long.class)),
                        nombre(row.get("ca", Long.class)),
                })
                .one()
                .defaultIfEmpty(new long[] {0L, 0L});

        Mono<List<PointParJour>[]> series = db.sql(PAR_JOUR)
                .bind("boutiqueId", boutiqueId).bind("depuis", depuis)
                .map((row, meta) -> new PointParJour[] {
                        new PointParJour(row.get("jour", LocalDate.class), nombre(row.get("n", Long.class))),
                        new PointParJour(row.get("jour", LocalDate.class), nombre(row.get("ca", Long.class))),
                })
                .all()
                .collectList()
                .map(StatistiquesDeVenteService::separer);

        Mono<List<LigneProduit>> produits = db.sql(PRODUITS)
                .bind("boutiqueId", boutiqueId).bind("depuis", depuis)
                .map((row, meta) -> new LigneProduit(
                        row.get("pid", UUID.class),
                        row.get("nom", String.class),
                        nombre(row.get("unites", Long.class)),
                        nombre(row.get("ca", Long.class)),
                        nombre(row.get("unites_promo", Long.class)),
                        nombre(row.get("ca_promo", Long.class))))
                .all()
                .collectList();

        Mono<List<ProduitVendu>> produitsDuMois = db.sql(PRODUITS_DU_MOIS)
                .bind("boutiqueId", boutiqueId)
                .map((row, meta) -> new ProduitVendu(
                        row.get("pid", UUID.class),
                        row.get("nom", String.class),
                        nombre(row.get("unites", Long.class)),
                        nombre(row.get("ca", Long.class))))
                .all()
                .collectList()
                .map(liste -> liste.stream()
                        .sorted(Comparator.comparingLong(ProduitVendu::unites).reversed())
                        .limit(LIMITE)
                        .collect(Collectors.toList()));

        Mono<List<Part>> parPays = parts(PAR_PAYS, boutiqueId, depuis);
        Mono<List<Part>> parCanal = parts(PAR_CANAL, boutiqueId, depuis);
        Mono<List<Part>> promoVsSans = parts(PROMO_VS_SANS, boutiqueId, depuis);

        return Mono.zip(synthese, series, produits, produitsDuMois, parPays, parCanal, promoVsSans)
                .map(t -> {
                    long[] s = t.getT1();
                    long commandes = s[0];
                    long ca = s[1];
                    List<PointParJour>[] deux = t.getT2();
                    List<LigneProduit> lignes = t.getT3();

                    long unites = lignes.stream().mapToLong(LigneProduit::unites).sum();
                    long panierMoyen = commandes > 0 ? ca / commandes : 0;

                    List<ProduitVendu> topUnites = lignes.stream()
                            .sorted(Comparator.comparingLong(LigneProduit::unites).reversed())
                            .limit(LIMITE)
                            .map(l -> new ProduitVendu(l.pid(), l.nom(), l.unites(), l.ca()))
                            .collect(Collectors.toList());

                    List<ProduitVendu> topCA = lignes.stream()
                            .sorted(Comparator.comparingLong(LigneProduit::ca).reversed())
                            .limit(LIMITE)
                            .map(l -> new ProduitVendu(l.pid(), l.nom(), l.unites(), l.ca()))
                            .collect(Collectors.toList());

                    List<ProduitVendu> topPromo = lignes.stream()
                            .filter(l -> l.unitesPromo() > 0)
                            .sorted(Comparator.comparingLong(LigneProduit::unitesPromo).reversed())
                            .limit(LIMITE)
                            .map(l -> new ProduitVendu(l.pid(), l.nom(), l.unitesPromo(), l.caPromo()))
                            .collect(Collectors.toList());

                    return new StatistiquesDeVente(
                            fenetreJours, ca, commandes, unites, panierMoyen,
                            deux[1], deux[0], topUnites, topCA, t.getT4(), topPromo,
                            t.getT5(), t.getT6(), t.getT7());
                });
    }

    private Mono<List<Part>> parts(String sql, UUID boutiqueId, LocalDateTime depuis) {
        return db.sql(sql)
                .bind("boutiqueId", boutiqueId).bind("depuis", depuis)
                .map((row, meta) -> new Part(
                        String.valueOf(row.get("cle", String.class)),
                        nombre(row.get("unites", Long.class)),
                        nombre(row.get("ca", Long.class))))
                .all()
                .collectList();
    }

    /** Separe les paires (commandes, CA) d'un meme jour en deux series. */
    @SuppressWarnings("unchecked")
    private static List<PointParJour>[] separer(List<PointParJour[]> paires) {
        List<PointParJour> commandes = new java.util.ArrayList<>();
        List<PointParJour> ca = new java.util.ArrayList<>();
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
