package com.abdatytch.auth_service.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO de réponse pour l'authentification OAuth2
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OAuth2AuthResponse {
    
    private String accessToken;
    private String refreshToken;
    private Long expiresIn;
    private String tokenType;
    private UserResponseDTO user;
    
    // Indique si le profil est complet ou nécessite une complétion
    private boolean profileComplete;
    
    // Token temporaire pour la complétion de profil (si profileComplete = false)
    private String tempToken;
    
    // Informations manquantes à compléter
    private String[] missingFields;

    // Second facteur EXIGE : le compte (social) a activé un 2FA.
    //
    // La connexion sociale n'échappe pas au 2FA de l'app : prouver son identité
    // chez Google/Facebook ne remplace pas le facteur que la personne a elle-
    // même posé ici. Quand c'est le cas, l'échange NE délivre PAS de jetons —
    // il renvoie {@code twoFactorRequired=true}, la liste des méthodes activées,
    // et un {@code tempToken} de reprise ; l'écran de retour demande le code,
    // puis {@code /oauth2/2fa/verify} délivre les jetons.
    private boolean twoFactorRequired;

    // Les méthodes 2FA activées par le compte (totp, sms, email), et SEULEMENT
    // celles-là — ne jamais proposer une méthode que la personne n'a pas posée.
    private String[] availableMethods;

    private String message;
}
