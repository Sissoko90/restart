package com.restart.delivery_service.dto.response;

import java.util.List;

/**
 * L'itinéraire routier de la position courante du livreur vers la destination,
 * pour que la carte de suivi dessine la ROUTE à suivre (et non un simple segment).
 *
 * <p>{@code geometrie} est le tracé, du livreur à l'arrivée : la vraie route
 * quand {@code source = VALHALLA}, une ligne droite à deux points en repli
 * ({@code HAVERSINE}). {@code distanceKm}/{@code dureeMinutes} sont routiers quand
 * la route l'est. Estimation INDICATIVE, calculée par geo — le frais facturé reste
 * résolu par les zones, jamais par cette distance.
 */
public record ItineraireResponse(double distanceKm, double dureeMinutes, String source,
                                 List<Point> geometrie) {

    /** Un point du tracé (WGS84). */
    public record Point(double latitude, double longitude) {
    }
}
