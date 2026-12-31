package com.restart.market_service.dto.response;

import java.util.UUID;

/**
 * Une ligne de l'onglet Stocks : une declinaison, avec le nom de son produit et
 * le drapeau « stock faible » deja calcule (le service connait le seuil effectif
 * — le seuil de la variante, ou le repli applicatif).
 */
public record StockLigneResponse(
        UUID produitId,
        String produitNom,
        UUID varianteId,
        String sku,
        String couleur,
        String taille,
        Integer stock,
        Integer seuilAlerteStock,
        boolean faible,
        Boolean actif) {
}
