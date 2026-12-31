package com.restart.order_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Creation d'un code promo PLATEFORME par l'administration.
 *
 * <p>Les regles semantiques fines (pourcentage 1..100, devise requise pour un
 * montant FIXE, fenetre coherente) sont verifiees par le service avec un
 * message lisible : une annotation ne peut pas exprimer une condition croisee.
 */
public record CreationPromoRequest(
        @NotBlank @Pattern(regexp = "(?i)[A-Z0-9]{3,40}",
                message = "Le code ne contient que des lettres et des chiffres (3 a 40)")
        String code,

        /** {@code POURCENT} ou {@code FIXE}. */
        @NotBlank String type,

        @NotNull @Positive Long valeur,

        @PositiveOrZero Long montantMin,

        LocalDateTime debut,
        LocalDateTime fin,

        /** Defaut vrai si absent. */
        Boolean actif,

        /** Plafond d'utilisations global ; nul = illimite. */
        @Positive Long usageMax,

        /** Visible parmi les promotions de l'accueil. */
        boolean visibleAccueil,

        @Size(max = 120) String libelle,
        @Size(max = 500) String description,

        /** Requise pour un montant FIXE ; ignoree pour un POURCENT. */
        @Size(max = 8) String devise) {
}
