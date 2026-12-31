package com.restart.auth_service.dto.request;

import com.restart.auth_service.constants.AppConstants;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Ré-authentification pour une action affaiblissante (désactiver un 2FA).
 *
 * <p>Désactiver un second facteur affaiblit le compte : on exige donc une preuve
 * fraîche que c'est bien le titulaire (et non une session volée). Le mot de passe
 * joue ce rôle de « step-up », à l'image du code exigé pour retirer le TOTP.
 *
 * <h2>Le champ {@code code}, optionnel ici mais exigé selon le compte</h2>
 *
 * Le mot de passe seul ne prouve pas la POSSESSION d'un facteur : qui vole une
 * session en connaît souvent déjà un. Quand le compte a un TOTP enrôlé, le
 * contrôleur exige EN PLUS un code TOTP (ou un code de secours) via ce champ —
 * c'est la même preuve fraîche que pour retirer le TOTP. Le champ reste
 * facultatif au niveau du DTO parce qu'un compte sans TOTP (SMS/e-mail seuls) n'a
 * pas de code à produire ici ; l'exigence réelle est décidée par le contrôleur,
 * selon ce que le compte peut prouver.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConfirmationMotDePasseRequest {

    @NotBlank(message = AppConstants.PASSWORD_REQUIRED_MESSAGE)
    private String password;

    /** Code TOTP ou code de secours. Exigé lorsque le compte a un TOTP enrôlé. */
    private String code;
}
