package com.restart.market_service.dto.response;

/**
 * La fiche de COLLECTE d'une boutique, pour delivery-service.
 *
 * <h2>Une vue étroite, délibérément</h2>
 *
 * delivery n'a besoin que de l'ORIGINE d'une livraison : où aller chercher le
 * colis. On ne renvoie donc PAS la fiche boutique complète (nom, propriétaire,
 * réseaux sociaux, statut de modération…) sur un endpoint interne — seulement
 * le lieu de collecte. Moins un contrat interne expose, moins il couple.
 *
 * <p>{@code latitude}/{@code longitude} peuvent être nuls tant que le vendeur
 * n'a pas posé son point sur la carte : delivery gère ce nul (le dispatch
 * complétera). C'est la raison pour laquelle cet endpoint renvoie toujours la
 * fiche dès que la boutique existe, même sans coordonnées.
 *
 * @param boutiqueId identifiant de la boutique
 * @param pays       pays de collecte (ISO alpha-2)
 * @param ville      ville de collecte
 * @param adresse    adresse de collecte
 * @param latitude   latitude du point de collecte (peut être nulle)
 * @param longitude  longitude du point de collecte (peut être nulle)
 */
public record BoutiquePickupResponse(String boutiqueId, String pays, String ville,
                                     String adresse, Double latitude, Double longitude) {
}
