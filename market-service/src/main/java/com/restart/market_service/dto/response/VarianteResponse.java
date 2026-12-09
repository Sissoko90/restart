package com.restart.market_service.dto.response;

import java.util.UUID;

/**
 * Une declinaison rendue a l'appelant.
 *
 * <p>{@code prix} est le prix de DETAIL. {@code prixGros} (nullable) et
 * {@code quantiteMiniGros} decrivent l'offre de GROS, quand elle existe. Le prix
 * reellement FACTURE est tranche cote serveur a la reservation, selon le type
 * d'acheteur et la quantite — cette reponse est informative.
 */
public record VarianteResponse(
        UUID id, String sku, String couleur, String taille,
        Long prix, Long prixGros, Integer quantiteMiniGros, Integer stock, Boolean actif) {
}
