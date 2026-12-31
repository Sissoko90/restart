package com.restart.setting_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une bannière, telle que le serveur la rend.
 *
 * <p>{@code imageUrl} est le lien SIGNÉ de l'image (nul tant qu'il n'y a pas
 * d'image ou qu'elle n'est pas signée) ; {@code imageDocumentId} est la
 * référence brute, que l'admin réutilise pour (re)poser l'image.
 */
public record BanniereResponse(
        UUID id,
        String message,
        String lien,
        String ton,
        boolean actif,
        int ordre,
        LocalDateTime debut,
        LocalDateTime fin,
        String imageDocumentId,
        String imageUrl,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
