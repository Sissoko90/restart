package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Une position transmise par le livreur en cours de course (suivi temps réel).
 *
 * <p>Seules la latitude et la longitude sont exigées. Le cap, la vitesse et la
 * précision sont facultatifs : un terminal les fournit quand il peut, et leur
 * absence ne doit pas faire échouer un relevé. Bornes validées pour qu'une
 * valeur absurde (lat hors [-90, 90]) soit rejetée en 400 au lieu d'être
 * stockée.
 */
public record PositionRequest(

        @NotNull
        @DecimalMin("-90.0") @DecimalMax("90.0")
        Double latitude,

        @NotNull
        @DecimalMin("-180.0") @DecimalMax("180.0")
        Double longitude,

        /** Cap en degrés (0–360), facultatif. */
        @DecimalMin("0.0") @DecimalMax("360.0")
        Double capDegres,

        /** Vitesse instantanée en km/h, facultative. */
        @PositiveOrZero
        Double vitesseKmh,

        /** Précision horizontale annoncée en mètres, facultative. */
        @PositiveOrZero
        Double precisionMetres) {
}
