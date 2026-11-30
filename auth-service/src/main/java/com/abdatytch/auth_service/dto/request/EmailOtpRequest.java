package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EmailOtpRequest {
    
    @NotBlank(message = AppConstants.EMAIL_REQUIRED_MESSAGE)
    @Pattern(regexp = AppConstants.EMAIL_PATTERN, message = AppConstants.EMAIL_INVALID_MESSAGE)
    @Size(max = AppConstants.EMAIL_MAX_LENGTH, message = AppConstants.EMAIL_TOO_LONG_MESSAGE)
    private String email;

    /**
     * Prénom, facultatif, pour personnaliser l'e-mail (« Bonjour {prenom} »).
     *
     * Rien ne dépend de lui côté sécurité : il n'alimente que la salutation du
     * gabarit, et {@code MoteurDeModeles} échappe en HTML toute variable rendue
     * dans le corps HTML — une injection via ce champ sort donc inerte. Le
     * {@code @Size} n'est pas là contre l'injection (déjà traitée au rendu) mais
     * borne l'entrée et aligne ce champ sur son frère
     * {@code EmailRegisterVerifyRequest.firstName}, qui porte la même limite.
     * Facultatif : {@code @Size} laisse passer {@code null} (connexion par code
     * sans nom).
     */
    @Size(max = 50, message = AppConstants.FIRSTNAME_TOO_LONG_MESSAGE)
    private String firstName;
}
