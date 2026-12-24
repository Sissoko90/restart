package com.restart.geo_service.dto.response;

import java.util.List;

/**
 * Distance, temps ET tracé entre deux points. {@code source} = VALHALLA (routé)
 * ou HAVERSINE (ligne droite, repli). Estimation INDICATIVE : le frais facturé
 * est résolu par les zones, pas par cette distance.
 *
 * <p>{@code geometrie} est le tracé à dessiner, de l'origine à la destination :
 * la vraie route quand {@code source = VALHALLA}, un simple segment à deux points
 * en repli. Toujours au moins deux points.
 */
public record ItineraireResponse(double distanceKm, double dureeMinutes, String source,
                                 List<Point> geometrie) {

    /** Un point du tracé (WGS84). */
    public record Point(double lat, double lng) {
    }
}
