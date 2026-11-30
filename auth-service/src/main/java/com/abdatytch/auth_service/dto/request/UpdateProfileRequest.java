package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Mise à jour des champs de PROFIL : prénom et nom.
 *
 * <p>L'adresse n'y figure plus. Elle se changeait ici sur simple session, sans
 * preuve de possession — une session détournée pouvait détourner un canal de
 * reprise de compte. Le changement d'adresse a désormais son parcours gardé
 * ({@code /email/change-request} + {@code /email/change-verify}, mot de passe +
 * code à la nouvelle adresse), jumeau du changement de numéro.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateProfileRequest {

    @Size(max = 50, message = AppConstants.FIRSTNAME_TOO_LONG_MESSAGE)
    private String firstName;

    @Size(max = 50, message = AppConstants.NAME_TOO_LONG_MESSAGE)
    private String lastName;
}
