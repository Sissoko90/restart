package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import com.abdatytch.auth_service.enums.UserRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

/**
 * DTO pour la création d'un utilisateur avec plusieurs rôles
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateUserWithRolesRequest {
    
    // Email OPTIONNEL : un compte peut être provisionné par téléphone seul (canal
    // SMS). La règle « au moins un contact » (email OU téléphone) est vérifiée
    // par le service, pas ici — Bean Validation ne sait pas exprimer un « OU »
    // entre deux champs sans validateur de classe. @Email tolère null.
    @Email(message = AppConstants.EMAIL_INVALID_MESSAGE)
    private String email;

    @Pattern(regexp = AppConstants.PHONE_PATTERN, message = AppConstants.PHONE_INVALID_MESSAGE)
    private String phoneNumber;
    
    @Pattern(regexp = "^\\+?[1-9]\\d{0,3}$", message = AppConstants.COUNTRY_CODE_INVALID_MESSAGE)
    private String countryCode;
    
    @NotBlank(message = AppConstants.FIRSTNAME_REQUIRED_MESSAGE)
    @Size(min = 2, max = 50, message = AppConstants.FIRSTNAME_TOO_LONG_MESSAGE)
    private String firstName;
    
    @NotBlank(message = AppConstants.NAME_REQUIRED_MESSAGE)
    @Size(min = 2, max = 50, message = AppConstants.NAME_TOO_LONG_MESSAGE)
    private String lastName;
    
    // Mot de passe OPTIONNEL. Présent → mode « standard » : l'admin fixe le mot de
    // passe, le compte est actif tout de suite. Absent → mode « invitation » : la
    // personne reçoit un lien à usage unique pour définir elle-même son mot de
    // passe (aucun secret ne transite), ce qui vérifie aussi son contact. @Size et
    // @Pattern tolèrent null (seul @NotBlank échouerait sur null) : la validation
    // ne s'applique donc qu'à un mot de passe réellement saisi.
    @Size(min = AppConstants.PASSWORD_MIN_LENGTH, max = AppConstants.PASSWORD_MAX_LENGTH, message = AppConstants.PASSWORD_SIZE_MESSAGE)
    @Pattern(regexp = AppConstants.PASSWORD_PATTERN, message = AppConstants.PASSWORD_PATTERN_MESSAGE)
    private String password;

    // Canal d'envoi du message d'identifiants (bienvenue ou lien de définition) :
    // « EMAIL » ou « SMS ». Doit correspondre à un contact présent — vérifié par
    // le service. Null toléré : le service choisit alors le seul contact
    // disponible (email s'il existe, sinon téléphone).
    @Pattern(regexp = "^(EMAIL|SMS)$", message = "Canal d'envoi invalide (EMAIL ou SMS)")
    private String canalEnvoi;

    @NotEmpty(message = "Au moins un rôle doit être spécifié")
    private Set<UserRole> roles;

    private UserRole primaryRole;
}
