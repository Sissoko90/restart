package com.restart.setting_service.dto.response;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Une « case » du calendrier d'un evenement, telle que le serveur la rend.
 *
 * <p>{@code jour} seul = journee simple ; {@code jour}..{@code jourFin} = plage
 * (type « 10-11 »). {@code imageUrl} est le lien SIGNE de l'image (nul tant
 * qu'il n'y a pas d'image ou qu'elle n'est pas signee) ; {@code imageDocumentId}
 * est la reference brute. {@code cibleCategorieId}/{@code cibleMarqueId} portent
 * le ciblage transverse (le frontend charge les produits depuis le catalogue).
 */
public record JourneeResponse(
        UUID id,
        UUID evenementId,
        LocalDate jour,
        LocalDate jourFin,
        String titre,
        String description,
        String lien,
        UUID cibleCategorieId,
        UUID cibleMarqueId,
        String imageDocumentId,
        String imageUrl,
        boolean actif,
        int ordre) {
}
