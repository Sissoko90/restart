package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Le code de remise (OTP) saisi par le livreur à la remise.
 *
 * <p>Dans le CORPS et non en paramètre d'URL : un code en query string finirait
 * dans les journaux d'accès et l'historique du navigateur — exactement ce qu'un
 * code à usage unique ne doit pas laisser traîner.
 */
public record RemiseRequest(
        @NotBlank @Size(max = 12) String code) {
}
