package com.restart.geo_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;

/**
 * Import d'un niveau du référentiel administratif d'un pays, depuis un
 * FeatureCollection GeoJSON (geoBoundaries ou équivalent).
 *
 * <ul>
 *   <li>{@code position} — le niveau visé, aligné sur {@code pays_niveau.position}
 *       (Mali : 1=Région, 2=Cercle, 3=Commune) ;</li>
 *   <li>{@code champNom} — la propriété de chaque Feature portant le nom de
 *       l'unité (défaut {@code shapeName}, convention geoBoundaries) ;</li>
 *   <li>{@code featureCollection} — le GeoJSON brut ; la géométrie est construite
 *       en base (ST_GeomFromGeoJSON), elle ne transite jamais en binaire.</li>
 * </ul>
 * Le parent de chaque unité est déduit par contenance spatiale, pas d'une
 * propriété — rien à fournir pour le chaînage.
 */
public record ImportReferentielRequest(
        @NotBlank(message = "Le pays est requis") String paysCode,
        @NotNull(message = "La position du niveau est requise") Integer position,
        String champNom,
        String source,
        @NotNull(message = "Le FeatureCollection GeoJSON est requis") JsonNode featureCollection) {
}
