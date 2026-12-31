package com.restart.setting_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Creation d'un evenement par l'administration.
 *
 * <p>Seul le {@code nom} est obligatoire. Le SLUG est DERIVE du nom par le
 * service (minuscules, tirets, unique). {@code debut}/{@code fin} programment la
 * fenetre ({@code null} = sans borne). {@code imageDocumentId} est la reference
 * de l'image deposee chez media-service.
 */
public record CreationEvenementRequest(
        @NotBlank(message = "Le nom est obligatoire")
        @Size(max = 160, message = "Le nom ne peut depasser 160 caracteres")
        String nom,

        String description,

        LocalDateTime debut,

        LocalDateTime fin,

        @Size(max = 64)
        String imageDocumentId,

        Boolean actif,

        Integer position) {
}
