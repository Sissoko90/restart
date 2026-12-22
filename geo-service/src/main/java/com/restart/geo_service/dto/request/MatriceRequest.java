package com.restart.geo_service.dto.request;

import java.util.List;

/**
 * Demande de matrice distance/temps : chaque origine vers chaque destination.
 * Les deux listes sont obligatoires et bornées (voir {@code routage.max-points}).
 */
public record MatriceRequest(List<PointRequest> origines, List<PointRequest> destinations) {
}
