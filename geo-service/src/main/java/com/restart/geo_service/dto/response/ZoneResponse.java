package com.restart.geo_service.dto.response;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.List;

/**
 * Une zone de livraison. {@code geometrie} est rendue en GeoJSON (ST_AsGeoJSON),
 * prête à tracer sur une carte. {@code mode} + {@code prixKm}/{@code fraisMin}/
 * {@code fraisMax} + {@code paliers} décrivent sa tarification (voir
 * {@code ModeTarif}) ; {@code paliers} est vide hors du mode PALIERS.
 */
public record ZoneResponse(
        String id,
        String paysCode,
        String nom,
        JsonNode geometrie,
        BigDecimal fraisLivraison,
        String devise,
        boolean actif,
        String mode,
        BigDecimal prixKm,
        BigDecimal fraisMin,
        BigDecimal fraisMax,
        List<PalierResponse> paliers,
        /** POLYGONE (dessin) | UNITES (union d'unités administratives). */
        String typeDefinition,
        /** Les unités composant la zone (mode UNITES) ; vide sinon. */
        List<UniteZone> unites) {

    /** Une unité (id + nom) rattachée à une zone « par unités ». */
    public record UniteZone(String id, String nom) {
    }
}
