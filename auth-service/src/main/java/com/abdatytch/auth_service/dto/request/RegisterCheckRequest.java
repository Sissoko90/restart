package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Vérification d'un code d'inscription SANS le consommer.
 *
 * <p>Volontairement léger : un identifiant ({@code phoneNumber} OU {@code email}
 * selon l'endpoint) et le code. PAS de mot de passe — contrairement aux DTO de
 * connexion {@code PhoneAuthVerifyRequest}/{@code EmailAuthVerifyRequest}, qui en
 * exigent un. On ne demande ici que ce que la vérification du code réclame.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegisterCheckRequest {

    /** Renseigné pour {@code /auth/phone/register-check}. */
    private String phoneNumber;

    /** Renseigné pour {@code /auth/email/register-check}. */
    private String email;

    @NotBlank(message = AppConstants.CODE_REQUIRED_MESSAGE)
    private String otp;
}
