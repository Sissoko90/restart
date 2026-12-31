package com.restart.delivery_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Vue d'une offre d'affectation (dispatch manuel/auto, acceptation, refus).
 */
public record AffectationResponse(
        UUID id,
        UUID deliveryId,
        String typePrestation,
        UUID livreurId,
        UUID partenaireId,
        String statut,
        LocalDateTime offertLe,
        LocalDateTime expireLe,
        LocalDateTime reponduLe,
        BigDecimal score,
        Integer rang,
        String motif) {
}
