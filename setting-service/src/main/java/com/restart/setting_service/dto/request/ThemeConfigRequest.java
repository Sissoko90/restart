package com.restart.setting_service.dto.request;

import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Configuration (upsert) d'un thème par l'administration : on l'active ou non,
 * on lui donne une fenêtre et un message optionnel. Le LOOK reste défini côté
 * frontend — on ne configure ici que l'activation.
 */
public record ThemeConfigRequest(
        Boolean actif,
        LocalDateTime debut,
        LocalDateTime fin,
        @Size(max = 200, message = "Le message ne peut dépasser 200 caractères")
        String messageOverride,
        @Size(max = 64)
        String heroDocumentId) {
}
