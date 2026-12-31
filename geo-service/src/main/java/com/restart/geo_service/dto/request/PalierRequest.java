package com.restart.geo_service.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;

/**
 * Une tranche de distance d'une zone en mode PALIERS : « de {@code distMinKm} à
 * {@code distMaxKm} km, le frais vaut {@code frais} ». {@code distMaxKm} nul = la
 * dernière tranche, ouverte (« au-delà de distMinKm »).
 */
public record PalierRequest(
        @NotNull(message = "La distance minimale est requise")
        @PositiveOrZero(message = "La distance minimale ne peut pas être négative")
        BigDecimal distMinKm,

        /** Borne haute (exclue) ; nulle pour la tranche ouverte finale. */
        @PositiveOrZero(message = "La distance maximale ne peut pas être négative")
        BigDecimal distMaxKm,

        @NotNull(message = "Le frais du palier est requis")
        @PositiveOrZero(message = "Le frais ne peut pas être négatif")
        BigDecimal frais) {
}
