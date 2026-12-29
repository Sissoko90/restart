package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Les corps de requête de la validation administrative de la flotte.
 */
public final class ValidationFlotteRequests {

    private ValidationFlotteRequests() {
    }

    /** Rejeter un livreur ou un véhicule : un motif, rendu au partenaire. */
    public record Rejet(
            @NotBlank @Size(max = 300) String motif) {
    }
}
