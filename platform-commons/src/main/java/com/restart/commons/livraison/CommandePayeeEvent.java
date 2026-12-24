package com.restart.commons.livraison;

import java.time.Instant;

/**
 * Une commande vient d'être payée : voici l'INSTANTANÉ nécessaire pour en faire
 * une livraison.
 *
 * <h2>L'événement porte l'instantané, pas une référence à relire</h2>
 *
 * delivery-service ne va pas relire la commande chez order pour en extraire la
 * destination : il la reçoit ici, figée au moment du paiement. Une adresse qui
 * changerait ensuite ne doit pas déplacer un colis déjà en route. C'est la même
 * discipline que l'instantané d'adresse sur la commande elle-même.
 *
 * <h2>Le frais de livraison est DÉJÀ calculé</h2>
 *
 * geo-service l'a calculé au passage en caisse, order l'a facturé et encaissé :
 * {@code fraisLivraison} est le tarif CLIENT, que delivery reprend tel quel — il
 * ne recalcule pas un prix divergent. Les coordonnées de la BOUTIQUE (origine)
 * ne sont pas ici : delivery les résout auprès de market-service, propriétaire
 * de la fiche boutique.
 *
 * <p>Les identifiants sont des chaînes opaques (même choix que
 * {@link com.restart.commons.paiement.PaiementStatutEvent}) : le contrat ne
 * couple pas les services à un type d'identifiant.
 *
 * @param commandeId          identifiant de la commande (opaque)
 * @param numero              numéro lisible de la commande
 * @param boutiqueId          la boutique d'origine (delivery y résout la collecte)
 * @param acheteurAuthUserId  le compte de l'acheteur (destinataire par défaut)
 * @param destinataire        nom du destinataire (instantané)
 * @param telephone           téléphone du destinataire (le livreur appelle)
 * @param pays                pays de destination (ISO alpha-2)
 * @param ville               ville de destination
 * @param adresse             adresse de destination
 * @param commune             commune / arrondissement (peut être nul)
 * @param quartier            quartier (peut être nul)
 * @param repere              point de repère libre (peut être nul)
 * @param latitude            latitude de destination (peut être nulle)
 * @param longitude           longitude de destination (peut être nulle)
 * @param fraisLivraison      tarif CLIENT déjà encaissé, en unité entière
 * @param devise              devise du frais
 * @param horodatage          instant du paiement
 */
public record CommandePayeeEvent(
        String commandeId,
        String numero,
        String boutiqueId,
        String acheteurAuthUserId,
        String destinataire,
        String telephone,
        String pays,
        String ville,
        String adresse,
        String commune,
        String quartier,
        String repere,
        Double latitude,
        Double longitude,
        Long fraisLivraison,
        String devise,
        Instant horodatage
) {
}
