package com.restart.delivery_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une pénalité, telle que vue par l'admin et par le partenaire. Le motif et le
 * statut sont rendus en code (l'étiquette lisible vient du frontend i18n).
 * {@code emiseLe} est l'horodatage d'émission (createdAt de l'entité).
 */
public record PenaliteResponse(
        UUID id,
        UUID partenaireId,
        UUID livraisonId,
        String motif,
        long montant,
        String devise,
        String statut,
        String note,
        String emisePar,
        LocalDateTime emiseLe) {
}
