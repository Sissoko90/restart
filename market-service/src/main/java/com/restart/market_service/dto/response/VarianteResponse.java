package com.restart.market_service.dto.response;

import java.util.UUID;

/**
 * Une declinaison rendue a l'appelant.
 *
 * <p>{@code prix} est le prix de DETAIL. {@code ancienPrix} (nullable) est le
 * prix barre (promo), public comme le prix de detail. {@code prixGros} (nullable)
 * et {@code quantiteMiniGros} decrivent l'offre de GROS, quand elle existe. Le
 * prix reellement FACTURE est tranche cote serveur a la reservation, selon le
 * type d'acheteur et la quantite — cette reponse est informative.
 *
 * <p>{@code seuilAlerteStock} (nullable) sert l'onglet Stocks du vendeur : ce
 * n'est ni une donnee sensible ni un terme de gros, et le {@code stock} lui-meme
 * est deja public.
 */
public record VarianteResponse(
        UUID id, String sku, String couleur, String taille,
        Long prix, Long ancienPrix, Long prixGros, Integer quantiteMiniGros,
        Integer stock, Integer seuilAlerteStock, Boolean actif) {
}
