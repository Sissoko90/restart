package com.restart.setting_service.dto.response;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Un evenement commercial, tel que le serveur le rend.
 *
 * <p>{@code imageUrl} est le lien SIGNE de l'image (nul tant qu'il n'y a pas
 * d'image ou qu'elle n'est pas signee) ; {@code imageDocumentId} est la
 * reference brute, que l'admin reutilise pour (re)poser l'image.
 *
 * <p>{@code statut} est l'etat DERIVE a la lecture (BROUILLON / PROGRAMME /
 * ACTIF / TERMINE) : il resume {@code actif} + fenetre.
 *
 * <p>{@code journees} est VIDE sur la liste publique, et porte les journees
 * actives triees (images signees) sur le detail par slug.
 */
public record EvenementResponse(
        UUID id,
        String nom,
        String slug,
        String description,
        LocalDateTime debut,
        LocalDateTime fin,
        String imageDocumentId,
        String imageUrl,
        String statut,
        boolean actif,
        int position,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        List<JourneeResponse> journees) {
}
