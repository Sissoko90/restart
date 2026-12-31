package com.restart.geo_service.dto.request;

/** Un point géographique (WGS84) d'une requête de matrice/itinéraire. */
public record PointRequest(double lat, double lng) {
}
