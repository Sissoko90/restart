package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Dépôt du mot de passe choisi par la personne, au bout du lien d'invitation.
 *
 * <p>Le {@code token} est le secret : à usage unique, à vie courte, fabriqué par
 * {@code JetonDefinitionMotDePasseRedis} et porté par le lien reçu. L'endpoint
 * qui consomme ce DTO est PUBLIC — la personne n'est pas encore connectée, c'est
 * justement ce que ce formulaire achève. Le même motif et les mêmes bornes que
 * {@code ResetPasswordRequest} s'appliquent au mot de passe : rien n'est accepté
 * ici qui serait refusé ailleurs.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DefinirMotDePasseRequest {

    @NotBlank(message = AppConstants.DEFINIR_MDP_TOKEN_REQUIS)
    private String token;

    @NotBlank(message = AppConstants.NEW_PASSWORD_REQUIRED_MESSAGE)
    @Size(min = AppConstants.PASSWORD_MIN_LENGTH, max = AppConstants.PASSWORD_MAX_LENGTH,
            message = AppConstants.PASSWORD_SIZE_MESSAGE)
    @Pattern(regexp = AppConstants.PASSWORD_PATTERN, message = AppConstants.PASSWORD_PATTERN_MESSAGE)
    private String nouveauMotDePasse;
}
