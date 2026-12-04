package com.abdatytch.auth_service.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Résultat d'une réinitialisation de mot de passe par un administrateur.
 *
 * <p>Ne porte JAMAIS le mot de passe en clair : il n'est connu que de
 * l'utilisateur, livré par le canal. La réponse dit seulement si la livraison a
 * abouti ({@code envoye}) et sur quel canal — pour que l'administrateur sache
 * s'il doit réessayer ou communiquer le mot de passe autrement.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReinitialisationMotDePasseResponse {

    /** Le mot de passe a bien été livré sur le canal. */
    private boolean envoye;

    /** Canal utilisé (EMAIL ou SMS), ou null si aucun envoi n'a été demandé. */
    private String canal;

    /** Message lisible pour l'administrateur (issue de l'opération). */
    private String message;
}
