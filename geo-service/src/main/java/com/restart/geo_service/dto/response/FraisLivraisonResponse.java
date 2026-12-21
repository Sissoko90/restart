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
        String devise) {

    public static FraisLivraisonResponse nonDesservi() {
        return new FraisLivraisonResponse(false, null, null, null, null);
    }
}
