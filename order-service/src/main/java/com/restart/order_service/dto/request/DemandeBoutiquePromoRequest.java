package com.restart.order_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Une boutique PROPOSE un code promo pour sa propre vitrine.
 *
 * <p>La portee (BOUTIQUE), la boutique concernee et le demandeur ne sont PAS
 * dans ce corps : le service les tient du jeton ({@code portee.boutiqueId()},
 * {@code portee.authUserId()}). Les accepter ici laisserait une boutique
 * proposer un code pour une autre.
 *
 * <p>Le code nait au statut DEMANDE : il n'est ni visible ni utilisable tant
 * que l'administration ne l'a pas approuve.
 */
public record DemandeBoutiquePromoRequest(
        @NotBlank @Pattern(regexp = "(?i)[A-Z0-9]{3,40}",
                message = "Le code ne contient que des lettres et des chiffres (3 a 40)")
        String code,

        /** {@code POURCENT} ou {@code FIXE}. */
        @NotBlank String type,

        @NotNull @Positive Long valeur,

        @PositiveOrZero Long montantMin,

        LocalDateTime debut,
        LocalDateTime fin,

        @Positive Long usageMax,

        @Size(max = 120) String libelle,
        @Size(max = 500) String description,

        /** Requise pour un montant FIXE. */
        @Size(max = 8) String devise) {
}
