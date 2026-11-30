package com.abdatytch.auth_service.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

/**
 * Réponse de l'action « ce n'est pas moi ».
 *
 * <p>{@code verrouille} vaut {@code true} quand le COMPTE a été verrouillé
 * (activation de sécurité désavouée) : le frontend pousse alors vers la
 * réinitialisation du mot de passe. {@code false} quand on n'a révoqué que
 * l'appareil suspect (nouvelle connexion désavouée).
 */
@Data
@Builder
@AllArgsConstructor
public class PasMoiResponse {
    private boolean verrouille;
    private String message;
}
