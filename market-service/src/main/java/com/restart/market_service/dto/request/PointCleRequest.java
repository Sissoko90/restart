package com.restart.market_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Un point-cle a enregistrer : une puce courte, sa position vient de l'ordre de la liste. */
public record PointCleRequest(
        @NotBlank(message = "Le texte du point-cle est requis")
        @Size(max = 140) String texte) {
}
