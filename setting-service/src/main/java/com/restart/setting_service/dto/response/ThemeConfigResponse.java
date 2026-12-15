package com.restart.setting_service.dto.response;

import java.time.LocalDateTime;

/** La configuration d'un thème, pour l'administration. */
public record ThemeConfigResponse(
        String id,
        boolean actif,
        LocalDateTime debut,
        LocalDateTime fin,
        String messageOverride,
        String heroDocumentId,
        String heroUrl,
        LocalDateTime updatedAt) {
}
