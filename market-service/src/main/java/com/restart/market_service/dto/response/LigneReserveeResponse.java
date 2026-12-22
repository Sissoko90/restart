package com.restart.market_service.dto.response;

import java.util.UUID;

/**
 * Une ligne reservee, avec l'INSTANTANE de ce qui a ete reserve.
 *
 * <h2>Pourquoi la reponse porte le prix et le nom</h2>
 *
 * order-service a besoin de ces valeurs pour figer sa ligne de commande. Les
 * lire par un second appel laisserait une fenetre : entre la reservation et la
 * lecture, la boutique peut changer le prix, et la commande porterait un
 * montant different de celui qui a ete reserve.
 *
 * <p>Un seul aller-retour, qui reserve ET rend ce qu'il a reserve. C'est la
 * seule facon d'avoir un prix dont on sait qu'il correspond au stock pris.
 *
 * @param boutiqueId la boutique, que order-service ne connait pas autrement et
 *                   dont il a besoin pour decouper le panier en une commande
 *                   par boutique
 * @param devise        portee par le produit, et non devinee : deux boutiques
 *                      de pays differents ne vendent pas dans la meme monnaie
 * @param sousPromotion vrai si le prix applique est un prix barre actif (promo
 *                      au detail). order-service le fige sur la ligne pour que
 *                      les ventes « sous promotion » soient distinguables plus
 *                      tard sans relire la variante (qui aura change).
 * @param prixReference l'ancien prix (barre) quand la ligne est en promo, sinon
 *                      {@code null} — de quoi recalculer la remise consentie
 * @param canal         {@code "DETAIL"} ou {@code "GROS"} : le tarif qui s'est
 *                      applique a CET acheteur pour CETTE quantite, decide par
 *                      {@code tarifer}. Permet la ventilation detail/gros des
 *                      ventes sans la redeviner apres coup.
 * @param boutiqueLat   latitude de la boutique (origine de la livraison), ou
 *                      {@code null} si la boutique ne s'est pas encore
 *                      geolocalisee
 * @param boutiqueLng   longitude de la boutique
 */
public record LigneReserveeResponse(
        UUID produitId,
        UUID varianteId,
        UUID boutiqueId,
        String pays,
        String nomProduit,
        String couleur,
        String taille,
        String sku,
        long prixUnitaire,
        String devise,
        int quantite,
        boolean sousPromotion,
        Long prixReference,
        String canal,
        // L'ORIGINE DE LA LIVRAISON, transportee par la reponse de reservation.
        //
        // order-service en a besoin pour calculer le frais par distance
        // (boutique -> client) sans un second appel : l'aller-retour de
        // reservation, qu'il fait deja, rend aussi la position de la boutique.
        // Un appel dedie ajouterait un mode de panne sur le chemin le plus
        // critique du parcours. Nulle quand la boutique n'a pas renseigne sa
        // position : order-service retombe alors sur le forfait de la zone,
        // jamais sur zero.
        Double boutiqueLat,
        Double boutiqueLng) {
}
