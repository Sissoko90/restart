package com.restart.setting_service.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Le calendrier complet d'un evenement : REMPLACEMENT COMPLET.
 *
 * <p>Comme la galerie d'une marque, l'ecran envoie l'etat voulu en entier ; le
 * service efface les journees existantes puis insere celles-ci (ordre compris).
 */
public record JourneesRequest(
        @Valid
        List<JourneeItem> journees) {

    /**
     * Une « case » du calendrier. Seul {@code jour} est obligatoire ;
     * {@code jourFin} (plage), ciblage et image sont optionnels.
     */
    public record JourneeItem(
            @NotNull(message = "Le jour est obligatoire")
            LocalDate jour,

            LocalDate jourFin,

            @Size(max = 160, message = "Le titre ne peut depasser 160 caracteres")
            String titre,

            String description,

            @Size(max = 500, message = "Le lien ne peut depasser 500 caracteres")
            String lien,

            UUID cibleCategorieId,

            UUID cibleMarqueId,

            @Size(max = 64)
            String imageDocumentId,

            Boolean actif,

            Integer ordre) {
    }
}
