package com.restart.market_service.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * La position géographique de la boutique : le point d'où partent ses livraisons.
 *
 * <h2>Pourquoi un endpoint à part, et non la modification complète</h2>
 *
 * Comme le logo ({@link ImagesBoutiqueRequest}) et l'identité de vitrine, poser sa
 * position ne doit pas redemander nom, RCCM, NIF ni une description de vingt
 * caractères, et ne RENVOIE PAS en modération : ce n'est pas une pièce du dossier.
 * Le vendeur place son repère sur une carte et l'enregistre aussitôt.
 *
 * <p>Les deux coordonnées sont obligatoires ensemble : une position, c'est un
 * point, pas une latitude orpheline. Les bornes rejettent une valeur absurde
 * (confusion lat/lng, saisie manuelle fautive) avant qu'elle ne fausse un calcul
 * de distance.
 */
public record PositionBoutiqueRequest(
        @NotNull(message = "La latitude est obligatoire")
        @DecimalMin(value = "-90", message = "Latitude hors bornes")
        @DecimalMax(value = "90", message = "Latitude hors bornes")
        Double latitude,

        @NotNull(message = "La longitude est obligatoire")
        @DecimalMin(value = "-180", message = "Longitude hors bornes")
        @DecimalMax(value = "180", message = "Longitude hors bornes")
        Double longitude) {
}
