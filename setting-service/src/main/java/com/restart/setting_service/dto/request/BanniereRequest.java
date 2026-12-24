package com.restart.setting_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Création ou modification d'une bannière par l'administration.
 *
 * <p>Seul le {@code message} est obligatoire. {@code debut}/{@code fin}
 * programment la fenêtre d'affichage ({@code null} = sans borne). {@code ton} :
 * « promo », « info » ou « warning » (le serveur retombe sur « promo » sinon).
 */
public record BanniereRequest(
        @NotBlank(message = "Le message est obligatoire")
        @Size(max = 200, message = "Le message ne peut dépasser 200 caractères")
        String message,

        @Size(max = 500, message = "Le lien ne peut dépasser 500 caractères")
        String lien,

        @Size(max = 20)
        String ton,

        Boolean actif,

        Integer ordre,

        LocalDateTime debut,

        LocalDateTime fin,

        @Size(max = 64)
        String imageDocumentId) {
}
