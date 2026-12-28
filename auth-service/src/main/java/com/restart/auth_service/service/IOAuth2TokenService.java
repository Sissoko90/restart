package com.restart.auth_service.service;

import com.restart.auth_service.dto.OAuth2TokenResponse;
import reactor.core.publisher.Mono;

/**
 * Délivrance de jetons OAuth2 « machine à machine » (flot client_credentials).
 *
 * <p>auth-service authentifie le client (identifiant + secret) et résout ses
 * scopes ; la <b>signature</b> du jeton reste à interface-service, seul
 * détenteur des clés privées. Le jeton émis emprunte exactement le même chemin
 * de signature qu'un jeton utilisateur, augmenté des claims
 * {@code {scope, token_use: "machine", client_id}} — si bien qu'il passe la
 * validation existante de la passerelle et des services sans modification, et
 * que la passerelle n'a qu'à APPLIQUER les scopes.
 */
public interface IOAuth2TokenService {

    /**
     * Délivre un jeton d'accès pour un client authentifié.
     *
     * @param grantType    doit valoir {@code client_credentials}
     * @param clientId     identifiant du client
     * @param clientSecret secret présenté (comparé à l'empreinte stockée)
     * @param scopeDemande scopes demandés, séparés par une espace ; vide = tous
     *                     les scopes autorisés du client
     * @return le jeton et les scopes réellement accordés
     */
    Mono<OAuth2TokenResponse> delivrer(String grantType, String clientId,
                                       String clientSecret, String scopeDemande);
}
