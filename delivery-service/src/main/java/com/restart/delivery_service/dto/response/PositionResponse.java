package com.restart.delivery_service.dto.response;

import java.time.Instant;

/**
 * La dernière position connue du livreur pour une mission.
 *
 * <p>Sert à deux usages : la valeur stockée dans Redis (sérialisée en JSON par
 * {@code SuiviService}) et la projection rendue par {@code GET
 * /deliveries/{id}/position}. {@code majLe} est posé par le serveur à
 * l'enregistrement — jamais par le client — pour que « à quand remonte cette
 * position » ne dépende pas de l'horloge du terminal.
 */
public record PositionResponse(
        double latitude,
        double longitude,
        Double capDegres,
        Double vitesseKmh,
        Double precisionMetres,
        Instant majLe) {
}
