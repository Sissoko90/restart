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
public class PhoneRegisterVerifyRequest {
    
    @NotBlank(message = AppConstants.PHONE_REQUIRED_MESSAGE)
    @Pattern(regexp = AppConstants.PHONE_PATTERN, message = AppConstants.PHONE_INVALID_MESSAGE)
    private String phoneNumber;
    
    @NotBlank(message = AppConstants.CODE_REQUIRED_MESSAGE)
    @Size(min = AppConstants.VERIFICATION_CODE_LENGTH, max = AppConstants.VERIFICATION_CODE_LENGTH, 
          message = AppConstants.CODE_SIZE_MESSAGE)
          
    @Pattern(regexp = AppConstants.CODE_NUMERIC_PATTERN, message = AppConstants.CODE_PATTERN_MESSAGE)
    private String otp;
    
    @NotBlank(message = AppConstants.PASSWORD_REQUIRED_MESSAGE)
    @Size(min = AppConstants.PASSWORD_MIN_LENGTH, max = AppConstants.PASSWORD_MAX_LENGTH, 
          message = AppConstants.PASSWORD_SIZE_MESSAGE)
    
    @Pattern(regexp = AppConstants.PASSWORD_PATTERN, 
             message = AppConstants.PASSWORD_PATTERN_MESSAGE)
    private String password;

    /**
     * Acceptation des conditions générales d'utilisation.
     *
     * Exigée par le SERVEUR, et non seulement par l'écran : une inscription qui
     * ne la porte pas, ou la porte à {@code false}, est refusée. Le compte créé
     * en garde ensuite la preuve (horodatage + version des CGU). {@code @NotNull}
     * couvre l'absence — {@code @AssertTrue} seul laisserait passer un champ
     * manquant.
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
