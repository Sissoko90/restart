package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Demande de remplacement de l'adresse électronique.
 *
 * <h2>Pourquoi le mot de passe actuel y figure</h2>
 *
 * Jumeau de {@link ChangementDeNumeroRequest}. L'adresse est, comme le numéro,
 * un canal de reprise de compte (confirmation, alertes, et, si elle est
 * vérifiée, {@code /auth/forgot-password}). Qui la remplace sur la seule
 * présentation d'une session détournée prendrait le contrôle de ces canaux. Le
 * mot de passe prouve donc le contrôle du compte, et un échec est compté comme
 * un échec de connexion.
 *
 * <h2>Aucun identifiant de compte</h2>
 *
 * Il vient du jeton vérifié, jamais du corps — l'IDOR impossible par
 * construction.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Remplacement de l'adresse : le code part a la NOUVELLE adresse")
public class ChangementDEmailRequest {

    /**
     * La nouvelle adresse. Le motif est le même qu'ailleurs dans le service :
     * une adresse mal formée échouerait à l'envoi, et la personne lirait une
     * panne là où il s'agit d'une saisie à corriger.
     */
    @NotBlank(message = AppConstants.EMAIL_REQUIRED_MESSAGE)
    @Email(message = AppConstants.EMAIL_INVALID_MESSAGE)
    @Size(max = AppConstants.EMAIL_MAX_LENGTH, message = AppConstants.EMAIL_TOO_LONG_MESSAGE)
    @Schema(description = "Nouvelle adresse", example = "nouvelle@exemple.test",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String nouvelEmail;

    /**
     * Mot de passe actuel. Exigé : voir la javadoc de la classe. Un échec est
     * compté comme un échec de connexion, sinon ce point d'entrée devient un
     * oracle à éprouver les mots de passe depuis une session volée.
     */
    @NotBlank(message = AppConstants.PASSWORD_REQUIRED_MESSAGE)
    @Schema(description = "Mot de passe actuel du compte",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String motDePasseActuel;
}
