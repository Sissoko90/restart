package com.restart.order_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Le refus d'une demande de code promo par l'administration.
 *
 * <p>Le motif est obligatoire : une boutique a le droit de savoir pourquoi sa
 * proposition est refusee, sinon elle la represente a l'identique.
 */
public record RefusDemandeRequest(
        @NotBlank @Size(max = 500) String motif) {
}
