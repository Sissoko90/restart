package com.restart.geo_service.dto.response;

import java.math.BigDecimal;

/**
 * Résultat de la résolution du frais de livraison pour un point. {@code desservi}
 * = false quand aucune zone active ne contient le point (le front affiche « zone
 * non desservie » plutôt qu'un frais nul trompeur).
 */
public record FraisLivraisonResponse(
        boolean desservi,
        String zoneId,
        String zoneNom,
        BigDecimal fraisLivraison,
        String devise,
        /** Mode de tarification appliqué (FORFAIT | PAR_KM | PALIERS). */
        String mode,
        /** Distance boutique→client retenue (km), nulle si aucune origine fournie. */
        BigDecimal distanceKm) {

    public static FraisLivraisonResponse nonDesservi() {
        return new FraisLivraisonResponse(false, null, null, null, null, null, null);
    }
}
