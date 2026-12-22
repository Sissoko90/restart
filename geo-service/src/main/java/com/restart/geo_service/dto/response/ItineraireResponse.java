package com.restart.geo_service.dto.response;

/**
 * Distance et temps entre deux points. {@code source} = VALHALLA (routé) ou
 * HAVERSINE (ligne droite, repli). Estimation INDICATIVE : le frais facturé est
 * résolu par les zones, pas par cette distance.
 */
public record ItineraireResponse(double distanceKm, double dureeMinutes, String source) {
}
