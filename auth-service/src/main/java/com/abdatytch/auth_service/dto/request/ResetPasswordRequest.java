package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Dépôt du nouveau mot de passe, contre un code reçu par NUMÉRO ou par ADRESSE.
 *
 * <p>Jumeau d'entrée de {@code ForgotPasswordRequest} : le même identifiant
 * revient, accompagné cette fois du code et du nouveau mot de passe. Le canal
 * n'est pas redemandé par un drapeau — il se lit de l'identifiant présent, et
 * {@code AuthServiceImpl.resetPassword} valide le code là où il a été stocké
 * ({@code validateCode} par numéro, {@code validateCodeByEmail} par adresse).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResetPasswordRequest {

    /**
     * Numéro E.164, quand c'est le canal choisi. Pas de {@code @NotBlank} :
     * l'adresse est l'autre canal, et {@link #isUnSeulCanalFourni()} exige qu'un
     * des deux soit là. Le motif demeure, pour la même raison que sur
     * {@code ForgotPasswordRequest}.
     */
    @Pattern(regexp = AppConstants.PHONE_PATTERN, message = AppConstants.PHONE_INVALID_MESSAGE)
    private String phoneNumber;

    @Email(message = AppConstants.EMAIL_INVALID_MESSAGE)
    private String email;

    @NotBlank(message = AppConstants.CODE_REQUIRED_MESSAGE)
    @Size(min = AppConstants.VERIFICATION_CODE_LENGTH, max = AppConstants.VERIFICATION_CODE_LENGTH, message = AppConstants.CODE_SIZE_MESSAGE)
    @Pattern(regexp = AppConstants.CODE_NUMERIC_PATTERN, message = AppConstants.CODE_PATTERN_MESSAGE)
    private String code;
    
    @NotBlank(message = AppConstants.NEW_PASSWORD_REQUIRED_MESSAGE)
    @Size(min = AppConstants.PASSWORD_MIN_LENGTH, max = AppConstants.PASSWORD_MAX_LENGTH, message = AppConstants.PASSWORD_SIZE_MESSAGE)
    @Pattern(regexp = AppConstants.PASSWORD_PATTERN, 
             message = AppConstants.PASSWORD_PATTERN_MESSAGE)
    private String newPassword;
    
    @NotBlank(message = AppConstants.CONFIRM_PASSWORD_REQUIRED_MESSAGE)
    private String confirmPassword;

    /**
     * Un canal, et un seul — le même identifiant qu'à la demande du code.
     *
     * <p>Les deux renseignés seraient ambigus : le code a été stocké sous un
     * seul des deux, et valider sous l'autre échouerait sans dire pourquoi.
     */
    @AssertTrue(message = AppConstants.RESEND_CANAL_UNIQUE_REQUIS)
    public boolean isUnSeulCanalFourni() {
        boolean parTelephone = phoneNumber != null && !phoneNumber.isBlank();
        boolean parAdresse = email != null && !email.isBlank();
        return parTelephone ^ parAdresse;
    }
}
