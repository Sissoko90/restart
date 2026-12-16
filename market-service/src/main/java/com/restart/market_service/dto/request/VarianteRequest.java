package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Une declinaison : couleur, taille, prix et stock propres.
 *
 * <p>{@code prix} est le prix de DETAIL. {@code prixGros} (optionnel) est le
 * prix du canal GROS, et {@code quantiteMiniGros} la quantite a partir de
 * laquelle il s'applique (defaut 1 si absent). Cocher le canal pro sur le
 * produit EXIGE un {@code prixGros} sur ses variantes — verifie au service.
 */
public record VarianteRequest(
        @Size(max = 64) String sku,
        @Size(max = 60) String couleur,
        @Size(max = 40) String taille,

        // La borne haute n'est pas cosmetique : un prix proche de Long.MAX_VALUE
        // fait deborder « prixUnitaire * quantite » au moment de la commande, et
        // le total devient negatif ou absurde. On plafonne donc TOUS les montants
        // (detail, barre, gros) a un milliard d'unites — largement au-dessus de
        // tout prix reel en FCFA, et sans risque d'overflow en aval.
        @NotNull(message = "Le prix de la variante est requis")
        @PositiveOrZero(message = "Le prix ne peut etre negatif")
        @Max(value = 1_000_000_000L, message = "Le prix ne peut depasser 1 000 000 000")
        Long prix,

        // Prix barre (promo). Optionnel. S'il est present, il doit etre STRICTEMENT
        // superieur au prix (une promo est une baisse) — verifie au service, car la
        // regle depend du prix de la meme variante.
        @PositiveOrZero(message = "Le prix barre ne peut etre negatif")
        @Max(value = 1_000_000_000L, message = "Le prix barre ne peut depasser 1 000 000 000")
        Long ancienPrix,

        @PositiveOrZero(message = "Le prix de gros ne peut etre negatif")
        @Max(value = 1_000_000_000L, message = "Le prix de gros ne peut depasser 1 000 000 000")
        Long prixGros,

        @Min(value = 1, message = "La quantite minimale de gros est au moins 1")
        Integer quantiteMiniGros,

        @NotNull(message = "Le stock est requis")
        @PositiveOrZero(message = "Le stock ne peut etre negatif")
        Integer stock,

        // Seuil « stock faible » (optionnel). null = repli applicatif (5).
        @PositiveOrZero(message = "Le seuil d'alerte ne peut etre negatif")
        Integer seuilAlerteStock) {
}
