package com.restart.geo_service.dto.response;

import java.time.LocalDateTime;
import java.util.Map;

/** Une adresse telle que rendue à son propriétaire. */
public record AdresseResponse(
        String id,
        String paysCode,
        Map<String, String> niveaux,
        String ligne,
        String repere,
        Double latitude,
        Double longitude,
        String destinataire,
        String telephone,
        boolean parDefaut,
        LocalDateTime creeLe) {
}
