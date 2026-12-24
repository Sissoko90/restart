package com.restart.geo_service.dto.response;

import com.restart.geo_service.dto.request.PointRequest;

import java.util.List;

/**
 * Matrice distance/temps. {@code trajets} a la forme {@code [origine][destination]} :
 * {@code trajets.get(i).get(j)} = trajet de {@code origines[i]} vers
 * {@code destinations[j]}. Les origines et destinations sont renvoyées pour que
 * l'appelant puisse associer chaque cellule à ses points sans supposer l'ordre.
 */
public record MatriceResponse(
        List<PointRequest> origines,
        List<PointRequest> destinations,
        List<List<Cellule>> trajets) {

    /** Une cellule de la matrice. {@code source} = VALHALLA | HAVERSINE. */
    public record Cellule(double distanceKm, double dureeMinutes, String source) {
    }
}
