package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Ré-authentification par mot de passe pour une action affaiblissante.
 *
 * <p>Désactiver un second facteur affaiblit le compte : on exige donc une preuve
 * fraîche que c'est bien le titulaire (et non une session volée). Le mot de passe
 * joue ce rôle de « step-up », à l'image du code exigé pour retirer le TOTP.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConfirmationMotDePasseRequest {

    @NotBlank(message = AppConstants.PASSWORD_REQUIRED_MESSAGE)
    private String password;
}
