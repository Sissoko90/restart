package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Les corps de requête de la validation administrative de la flotte.
 *
 * <p>Valider comme rejeter portent la RÉVISION vue par l'admin
 * ({@code revisionVue} = l'{@code updatedAt} de la fiche affichée) : l'approbation
 * est ainsi liée au contenu réellement contrôlé. Si le partenaire a modifié la
 * fiche entre la consultation et la décision, la révision ne correspond plus et le
 * serveur rend 409 (cf. {@code ValidationFlotteService}).
 */
public final class ValidationFlotteRequests {

    private ValidationFlotteRequests() {
    }

    /** Valider un livreur ou un véhicule : la révision consultée, pour éviter d'approuver un contenu modifié. */
    public record Validation(
            @NotNull LocalDateTime revisionVue) {
    }

    /** Rejeter un livreur ou un véhicule : un motif rendu au partenaire + la révision consultée. */
    public record Rejet(
            @NotBlank @Size(max = 300) String motif,
            @NotNull LocalDateTime revisionVue) {
    }
}
