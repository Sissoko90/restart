package com.restart.setting_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Creation ou modification d'une affiche par l'administration.
 *
 * <p>Seul le {@code titre} est obligatoire. {@code debut}/{@code fin}
 * programment la fenetre ({@code null} = sans borne). {@code ton} : « promo »,
 * « info » ou « warning » (le serveur retombe sur « promo » sinon).
 * {@code imageDocumentId} est la reference de l'image deposee chez media-service.
 */
public record AfficheRequest(
        @NotBlank(message = "Le titre est obligatoire")
        @Size(max = 120, message = "Le titre ne peut depasser 120 caracteres")
        String titre,

        @Size(max = 200, message = "Le sous-titre ne peut depasser 200 caracteres")
        String sousTitre,

        @Size(max = 500, message = "Le lien ne peut depasser 500 caracteres")
        String lien,

        @Size(max = 20)
        String ton,

        Boolean actif,

        Integer ordre,

        LocalDateTime debut,

        LocalDateTime fin,

        @Size(max = 64)
        String imageDocumentId,

        // --- Campagne : tous OPTIONNELS (null = pas de video / pas de ciblage) ---

        @Size(max = 500, message = "L'URL de la video ne peut depasser 500 caracteres")
        String videoUrl,

        UUID cibleCategorieId,

        UUID cibleMarqueId) {
}
