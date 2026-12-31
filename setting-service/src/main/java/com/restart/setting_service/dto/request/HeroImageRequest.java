package com.restart.setting_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Création ou modification d'une image de hero par l'administration.
 *
 * <p>Seule l'{@code imageDocumentId} est obligatoire (une image sans fichier
 * n'a rien à montrer). {@code titre} sert de texte alternatif ; {@code lien}
 * est l'éventuelle destination au clic ; {@code ordre} règle la rotation.
 */
public record HeroImageRequest(
        @NotBlank(message = "L'image est obligatoire")
        @Size(max = 64)
        String imageDocumentId,

        @Size(max = 120, message = "Le titre ne peut dépasser 120 caractères")
        String titre,

        @Size(max = 500, message = "Le lien ne peut dépasser 500 caractères")
        String lien,

        Boolean actif,

        Integer ordre) {
}
