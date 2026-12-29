package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Les corps de requête des pénalités partenaires (admin). Regroupés : ils ne
 * servent que ce chantier.
 */
public final class PenaliteRequests {

    private PenaliteRequests() {
    }

    /**
     * Émission d'une pénalité par l'admin. {@code motif} est validé contre
     * {@link com.restart.delivery_service.enums.MotifPenalite} par le service (un
     * code inconnu → 400). {@code montant} est en unités entières (XOF).
     * {@code livraisonId} vise une mission précise, facultativement.
     */
    public record EmettrePenalite(
            @NotBlank @Size(max = 40) String motif,
            @NotNull @Positive Long montant,
            @Size(max = 8) String devise,
            @Size(max = 2000) String note,
            UUID livraisonId) {
    }
}
