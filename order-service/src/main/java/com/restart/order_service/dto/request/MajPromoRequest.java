package com.restart.order_service.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * Modification d'un code promo existant par l'administration.
 *
 * <p>Le {@code code} lui-meme n'est PAS modifiable : il circule, est memorise,
 * peut avoir ete affiche. Le changer casserait les paniers qui le portent. On
 * desactive un code et on en cree un autre.
 */
public record MajPromoRequest(
        @NotNull @Positive Long valeur,
        @PositiveOrZero Long montantMin,
        LocalDateTime debut,
        LocalDateTime fin,
        Boolean actif,
        @Positive Long usageMax,
        boolean visibleAccueil,
        @Size(max = 120) String libelle,
        @Size(max = 500) String description,
        @Size(max = 8) String devise) {
}
