package com.restart.geo_service.dto.response;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;

/**
 * Une zone de livraison. {@code geometrie} est rendue en GeoJSON (ST_AsGeoJSON),
 * prête à tracer sur une carte.
 */
public record ZoneResponse(
        String id,
        String paysCode,
        String nom,
        JsonNode geometrie,
        BigDecimal fraisLivraison,
        String devise,
        boolean actif) {
}
