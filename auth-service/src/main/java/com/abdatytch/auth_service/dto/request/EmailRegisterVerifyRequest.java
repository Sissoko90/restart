package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
public class EmailRegisterVerifyRequest {
    
    @NotBlank(message = AppConstants.EMAIL_REQUIRED_MESSAGE)
    @Pattern(regexp = AppConstants.EMAIL_PATTERN, message = AppConstants.EMAIL_INVALID_MESSAGE)
    @Size(max = AppConstants.EMAIL_MAX_LENGTH, message = AppConstants.EMAIL_TOO_LONG_MESSAGE)
    private String email;
    
    @NotBlank(message = AppConstants.CODE_REQUIRED_MESSAGE)
    @Size(min = AppConstants.VERIFICATION_CODE_LENGTH, max = AppConstants.VERIFICATION_CODE_LENGTH, 
          message = AppConstants.CODE_SIZE_MESSAGE)
    @Pattern(regexp = AppConstants.CODE_NUMERIC_PATTERN, message = AppConstants.CODE_PATTERN_MESSAGE)
    private String otp;
    
    @NotBlank(message = AppConstants.FIRSTNAME_REQUIRED_MESSAGE)
    @Size(max = 50, message = AppConstants.FIRSTNAME_TOO_LONG_MESSAGE)
    private String firstName;
    
    @NotBlank(message = AppConstants.NAME_REQUIRED_MESSAGE)
    @Size(max = 50, message = AppConstants.NAME_TOO_LONG_MESSAGE)
    private String lastName;
    
    @NotBlank(message = AppConstants.PHONE_REQUIRED_MESSAGE)
    @Pattern(regexp = AppConstants.PHONE_PATTERN, message = AppConstants.PHONE_INVALID_MESSAGE)
    @Size(max = AppConstants.PHONE_MAX_LENGTH, message = AppConstants.PHONE_TOO_LONG_MESSAGE)
    private String phoneNumber;
    
    @NotBlank(message = AppConstants.COUNTRY_CODE_REQUIRED_MESSAGE)
    @Size(min = 2, max = 5, message = AppConstants.COUNTRY_CODE_INVALID_MESSAGE)
    private String countryCode;
    
    @NotBlank(message = AppConstants.PASSWORD_REQUIRED_MESSAGE)
    @Size(min = AppConstants.PASSWORD_MIN_LENGTH, max = AppConstants.PASSWORD_MAX_LENGTH, 
          message = AppConstants.PASSWORD_SIZE_MESSAGE)
    @Pattern(regexp = AppConstants.PASSWORD_PATTERN, 
             message = AppConstants.PASSWORD_PATTERN_MESSAGE)
    private String password;

    /**
     * Acceptation des conditions générales d'utilisation — exigée par le
     * serveur. Voir {@link PhoneRegisterVerifyRequest} : même règle, même preuve
     * conservée (horodatage + version).
     */
    @NotNull(message = AppConstants.CGU_REQUIRED_MESSAGE)
    @AssertTrue(message = AppConstants.CGU_REQUIRED_MESSAGE)
    private Boolean acceptCGU;

    /* LE CHAMP `desiredRole` A ETE RETIRE.
     *
     * Il laissait le demandeur choisir son role. Le serveur refusait ADMIN et
     * SUPER_ADMIN, et acceptait tout le reste : MERCHANT, DRIVER, PHARMACY,
     * RESTAURANT, SUPERMARKET et DISPATCHER etaient auto-attribuables par un
     * inconnu, au corps de la requete d'inscription.
     *
     * Une inscription donne USER. Tout autre role se donne par une
     * administration, ou se gagne par un dossier valide — et dans ce dernier
     * cas ce n'est pas un role : etre professionnel, c'est avoir une boutique
     * APPROUVEE, ce que market-service sait seul.
     *
     * Voir AuthServiceImpl.roleDUneInscription pour le raisonnement complet.
     */
}
