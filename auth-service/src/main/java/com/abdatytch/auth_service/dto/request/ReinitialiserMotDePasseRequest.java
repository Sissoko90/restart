package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Réinitialisation du mot de passe d'un utilisateur PAR UN ADMINISTRATEUR.
 *
 * <p>Deux modes :
 * <ul>
 *   <li>{@code GENERE} : le serveur tire un mot de passe temporaire LISIBLE (sans
 *       caractères ambigus, mais conforme à la politique) et le livre sur le
 *       canal choisi. {@code motDePasse} est ignoré.</li>
 *   <li>{@code FOURNI} : l'administrateur impose {@code motDePasse} (validé contre
 *       la politique). Il est livré aussi sur le canal, s'il est précisé.</li>
 * </ul>
 *
 * <p>{@code canalEnvoi} est obligatoire en mode {@code GENERE} (sinon l'utilisateur
 * ne connaîtrait jamais son nouveau mot de passe) ; le service le vérifie.
 */
@Data
public class ReinitialiserMotDePasseRequest {

    @NotBlank(message = "Le mode est obligatoire (GENERE ou FOURNI)")
    @Pattern(regexp = "^(GENERE|FOURNI)$", message = "Mode invalide (GENERE ou FOURNI)")
    private String mode;

    /**
     * Mot de passe imposé en mode {@code FOURNI}. Toléré null ici (mode
     * {@code GENERE}) : {@code @Size}/{@code @Pattern} ne s'appliquent qu'à une
     * valeur réellement saisie ; le service exige sa présence en mode FOURNI.
     */
    @Size(min = AppConstants.PASSWORD_MIN_LENGTH, max = AppConstants.PASSWORD_MAX_LENGTH,
            message = AppConstants.PASSWORD_SIZE_MESSAGE)
    @Pattern(regexp = AppConstants.PASSWORD_PATTERN, message = AppConstants.PASSWORD_PATTERN_MESSAGE)
    private String motDePasse;

    @Pattern(regexp = "^(EMAIL|SMS)$", message = "Canal d'envoi invalide (EMAIL ou SMS)")
    private String canalEnvoi;
}
