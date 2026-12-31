package com.restart.auth_service.exception;

import org.springframework.http.HttpStatus;

/**
 * Échec de délivrance d'un jeton sur {@code POST /oauth2/token}.
 *
 * <p>Le point d'entrée {@code /oauth2/token} est un endpoint OAuth2 standard :
 * ses erreurs suivent le format de la RFC 6749 §5.2 — un objet
 * {@code {"error": "...", "error_description": "..."}} — et non les trois
 * conventions d'erreur internes de la plateforme. Un client OAuth2 générique
 * attend précisément ce format ; s'en écarter le rendrait inutilisable avec les
 * bibliothèques clientes existantes.
 *
 * <p>{@link #error} est l'un des codes normalisés : {@code invalid_request},
 * {@code invalid_client}, {@code invalid_scope}, {@code unsupported_grant_type}.
 * {@link #status} porte le code HTTP associé — {@code invalid_client} répond 401
 * (authentification du client en échec), les autres 400.
 */
public class OAuth2TokenException extends RuntimeException {

    private final String error;
    private final HttpStatus status;

    public OAuth2TokenException(String error, String description, HttpStatus status) {
        super(description);
        this.error = error;
        this.status = status;
    }

    public String getError() {
        return error;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static OAuth2TokenException invalidRequest(String description) {
        return new OAuth2TokenException("invalid_request", description, HttpStatus.BAD_REQUEST);
    }

    public static OAuth2TokenException invalidClient(String description) {
        return new OAuth2TokenException("invalid_client", description, HttpStatus.UNAUTHORIZED);
    }

    public static OAuth2TokenException invalidScope(String description) {
        return new OAuth2TokenException("invalid_scope", description, HttpStatus.BAD_REQUEST);
    }

    public static OAuth2TokenException unsupportedGrantType(String description) {
        return new OAuth2TokenException("unsupported_grant_type", description, HttpStatus.BAD_REQUEST);
    }
}
