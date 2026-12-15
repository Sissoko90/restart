package com.restart.setting_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une affiche, telle que le serveur la rend.
 *
 * <p>{@code imageUrl} est le lien SIGNE de l'image (nul tant qu'il n'y a pas
 * d'image ou qu'elle n'est pas signee) ; {@code imageDocumentId} est la
 * reference brute, que l'admin reutilise pour (re)poser l'image.
 *
 * <p>{@code statut} est l'etat DERIVE de la campagne (BROUILLON / PROGRAMME /
 * ACTIF / TERMINE), calcule a la lecture ; il resume actif + fenetre. Les champs
 * {@code videoUrl}, {@code cibleCategorieId} et {@code cibleMarqueId} portent le
 * ciblage transverse (le frontend charge les produits associes depuis le
 * catalogue a partir de la categorie/marque).
 */
public record AfficheResponse(
        UUID id,
        String titre,
        String sousTitre,
        String lien,
        String ton,
        boolean actif,
        int ordre,
        LocalDateTime debut,
        LocalDateTime fin,
        String imageDocumentId,
        String imageUrl,
        String statut,
        String videoUrl,
        UUID cibleCategorieId,
        UUID cibleMarqueId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
