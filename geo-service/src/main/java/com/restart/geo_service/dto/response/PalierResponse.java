package com.restart.geo_service.dto.response;

import java.math.BigDecimal;

/**
 * Une tranche de distance d'une zone en mode PALIERS, telle qu'on la rend à
 * l'administration (pour afficher et rééditer la grille tarifaire).
 * {@code distMaxKm} nul = tranche ouverte finale.
 */
public record PalierResponse(
        BigDecimal distMinKm,
        BigDecimal distMaxKm,
        BigDecimal frais) {
}
