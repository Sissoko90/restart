package com.restart.order_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Appliquer un code promo au panier.
 *
 * <p>Le code est normalise en MAJUSCULES par le service : l'acheteur ne doit pas
 * echouer pour une casse.
 */
public record AppliquerCodeRequest(
        @NotBlank @Size(max = 40) String code) {
}
