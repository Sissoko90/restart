package com.restart.geo_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;

/**
 * Création d'une zone de livraison. {@code geojson} = géométrie GeoJSON (Polygon
 * ou MultiPolygon) en WGS84, ou un objet Feature dont on prendra la géométrie.
 * La géométrie est construite en base (ST_GeomFromGeoJSON) : elle ne transite
 * jamais comme type binaire, ce qui garde l'accès 100 % réactif.
 */
public record ZoneRequest(
        @NotBlank(message = "Le pays est requis") String paysCode,
        @NotBlank(message = "Le nom de la zone est requis") String nom,
        @NotNull(message = "La géométrie GeoJSON est requise") JsonNode geojson,
        @NotNull(message = "Le frais de livraison est requis")
        @PositiveOrZero(message = "Le frais de livraison ne peut pas être négatif") BigDecimal fraisLivraison,
        String devise) {
}
