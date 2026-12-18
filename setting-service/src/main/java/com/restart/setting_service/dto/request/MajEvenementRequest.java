package com.restart.setting_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Modification d'un evenement par l'administration.
 *
 * <p>Meme forme que {@link CreationEvenementRequest}, mais le SLUG NE change PAS
 * au renommage (comme une marque ou une categorie) : une URL publiee et indexee
 * ne doit pas mourir sur une correction du nom.
 */
public record MajEvenementRequest(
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
