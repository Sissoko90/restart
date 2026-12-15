package com.restart.setting_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une image du hero, telle que le serveur la rend.
 *
 * <p>{@code imageUrl} est le lien SIGNÉ de l'image (nul si media-service n'a pas
 * répondu) ; {@code imageDocumentId} est la référence brute, que l'admin
 * réutilise pour (re)poser l'image.
 */
public record HeroImageResponse(
        UUID id,
        String imageDocumentId,
        String imageUrl,
        String titre,
        String lien,
        boolean actif,
        int ordre,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
