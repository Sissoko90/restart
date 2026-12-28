package com.restart.auth_service.dto;

/**
 * Jeton délivré par {@code POST /oauth2/token} (flot client_credentials).
 *
 * <p>Résultat interne du service. Le contrôleur le transpose en corps HTTP aux
 * clés {@code snake_case} de la RFC 6749 ({@code access_token}, {@code token_type},
 * {@code expires_in}, {@code scope}) — comme {@code InternalJwtController}
 * construit sa réponse à la main, pour que la sérialisation ne dépende d'aucune
 * annotation ni de la version de Jackson.
 *
 * <p>Aucun jeton de rafraîchissement : la RFC 6749 §4.4.3 l'interdit pour
 * client_credentials — un client qui peut présenter son secret n'a qu'à
 * redemander un jeton.
 */
public record OAuth2TokenResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        String scope) {
}
