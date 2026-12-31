package com.restart.market_service.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Un ajustement de stock declare par le vendeur.
 *
 * <p>{@code nouveauStock} est une valeur ABSOLUE (l'inventaire reel), pas un
 * delta : le vendeur declare ce qu'il a, le service calcule la variation pour
 * l'historique. {@code motif} est libre et facultatif (« reception commande »,
 * « casse », « inventaire »).
 */
public record AjustementStockRequest(
        @NotNull(message = "Le nouveau stock est requis")
        @PositiveOrZero(message = "Le stock ne peut etre negatif")
        Integer nouveauStock,

        @Size(max = 200) String motif) {
}
