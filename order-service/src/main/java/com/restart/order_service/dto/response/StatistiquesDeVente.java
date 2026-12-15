package com.restart.order_service.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * La synthese de VENTES d'une boutique, agregee a la requete.
 *
 * <h2>Ventes, pas catalogue</h2>
 *
 * market-service dit combien d'articles une boutique a publies ; order-service
 * seul sait ce qui s'est VENDU. Ce DTO porte donc le chiffre d'affaires, les
 * unites, les meilleures ventes, la ventilation par pays et par canal, et la
 * part sous promotion — tout ce qui se lit depuis {@code commande} et
 * {@code commande_ligne}, et nulle part ailleurs.
 *
 * <h2>Aucune donnee personnelle</h2>
 *
 * Volontairement : ni nom, ni adresse, ni identifiant d'acheteur. Une synthese
 * de ventes n'en a pas besoin, et un vendeur n'a pas a lire la clientele d'un
 * voisin si un jour ce DTO fuyait.
 *
 * @param chiffreAffaires   somme nette due a la boutique sur les ventes
 *                          encaissees de la fenetre (ce qu'elle touche)
 * @param commandes         nombre de commandes encaissees sur la fenetre
 * @param unitesVendues     total des quantites vendues
 * @param panierMoyen       chiffreAffaires / commandes (0 si aucune)
 * @param caParJour         serie du CA net par jour, pour la courbe
 * @param commandesParJour  serie du nombre de commandes par jour
 * @param topParUnites      meilleures ventes par quantite
 * @param topParCA          meilleures ventes par chiffre d'affaires articles
 * @param produitsDuMois    meilleures ventes du MOIS calendaire courant
 * @param topSousPromotion  meilleures ventes realisees SOUS promotion
 * @param parPays           repartition des ventes par pays de livraison
 * @param parCanal          repartition detail / gros
 * @param promoVsSans       part des ventes sous promotion vs plein tarif
 */
public record StatistiquesDeVente(
        int fenetreJours,
        long chiffreAffaires,
        long commandes,
        long unitesVendues,
        long panierMoyen,
        List<PointParJour> caParJour,
        List<PointParJour> commandesParJour,
        List<ProduitVendu> topParUnites,
        List<ProduitVendu> topParCA,
        List<ProduitVendu> produitsDuMois,
        List<ProduitVendu> topSousPromotion,
        List<Part> parPays,
        List<Part> parCanal,
        List<Part> promoVsSans) {

    /** Un point d'une courbe : une date et sa valeur (CA ou nombre). */
    public record PointParJour(LocalDate jour, long valeur) {
    }

    /** Un produit vendu, avec ses unites et son chiffre d'affaires articles. */
    public record ProduitVendu(UUID produitId, String nomProduit, long unites,
                               long chiffreAffaires) {
    }

    /** Une part d'une ventilation : une cle (pays, canal, promo) et ses totaux. */
    public record Part(String cle, long unites, long chiffreAffaires) {
    }
}
