package com.restart.auth_service.service.impl;

import com.restart.auth_service.client.InterfaceServiceClient;
import com.restart.auth_service.dto.OAuth2TokenResponse;
import com.restart.auth_service.entities.OAuthClient;
import com.restart.auth_service.exception.OAuth2TokenException;
import com.restart.auth_service.repository.OAuthClientRepository;
import com.restart.auth_service.service.IMotDePasseService;
import com.restart.auth_service.service.IOAuth2TokenService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Voir {@link IOAuth2TokenService}.
 *
 * <h2>L'ordre des contrôles ferme un oracle d'énumération</h2>
 *
 * <p>Sur un client INCONNU, on paie quand même le coût d'une vérification BCrypt
 * ({@code egaliserLeTemps}) avant de refuser : sans cela, un client inexistant
 * répondrait plus vite qu'un client existant au mauvais secret, et cette
 * différence de temps révélerait quels identifiants existent. Même raison que
 * sur le chemin de connexion des utilisateurs.
 */
@Service
@Slf4j
public class OAuth2TokenServiceImpl implements IOAuth2TokenService {

    private static final String GRANT_CLIENT_CREDENTIALS = "client_credentials";

    /**
     * Marque le jeton comme émis pour une MACHINE. La passerelle n'applique les
     * scopes qu'aux jetons portant ce claim : les jetons utilisateurs, qui ne
     * le portent pas, traversent sans y être soumis.
     */
    private static final String TOKEN_USE_MACHINE = "machine";

    /**
     * {@code projectId} porté par le jeton machine. Rend lisible, dans n'importe
     * quel jeton, qu'il provient du flot client_credentials et non d'un parcours
     * d'utilisateur final.
     */
    private static final String PROJET_CLIENT_CREDENTIALS = "oauth2-client-credentials";

    private final OAuthClientRepository clientRepository;
    private final IMotDePasseService motDePasseService;
    private final InterfaceServiceClient interfaceServiceClient;

    public OAuth2TokenServiceImpl(OAuthClientRepository clientRepository,
                                  IMotDePasseService motDePasseService,
                                  InterfaceServiceClient interfaceServiceClient) {
        this.clientRepository = clientRepository;
        this.motDePasseService = motDePasseService;
        this.interfaceServiceClient = interfaceServiceClient;
    }

    @Override
    public Mono<OAuth2TokenResponse> delivrer(String grantType, String clientId,
                                              String clientSecret, String scopeDemande) {
        if (grantType == null || !GRANT_CLIENT_CREDENTIALS.equals(grantType)) {
            return Mono.error(OAuth2TokenException.unsupportedGrantType(
                    "Seul grant_type=client_credentials est pris en charge"));
        }
        if (clientId == null || clientId.isBlank()
                || clientSecret == null || clientSecret.isBlank()) {
            return Mono.error(OAuth2TokenException.invalidRequest(
                    "client_id et client_secret sont requis"));
        }

        return clientRepository.findByClientIdAndActifIsTrue(clientId)
                // Client inconnu (ou désactivé) : on paie tout de même le coût
                // d'une vérification, puis on refuse — voir le javadoc de classe.
                .switchIfEmpty(Mono.defer(() -> motDePasseService.egaliserLeTemps(clientSecret)
                        .then(Mono.error(OAuth2TokenException.invalidClient(
                                "Client inconnu ou secret invalide")))))
                .flatMap(client -> motDePasseService
                        .correspond(clientSecret, client.getClientSecretHash())
                        .flatMap(ok -> {
                            if (!ok) {
                                return Mono.error(OAuth2TokenException.invalidClient(
                                        "Client inconnu ou secret invalide"));
                            }
                            return signerPourClient(client, scopeDemande);
                        }));
    }

    private Mono<OAuth2TokenResponse> signerPourClient(OAuthClient client, String scopeDemande) {
        String scopesAccordes;
        try {
            scopesAccordes = resoudreScopes(client.getScopes(), scopeDemande);
        } catch (OAuth2TokenException e) {
            return Mono.error(e);
        }

        final String scope = scopesAccordes;
        Map<String, Object> customClaims = Map.of(
                "scope", scope,
                "token_use", TOKEN_USE_MACHINE,
                "client_id", client.getClientId());

        // La signature est déléguée à interface-service (seul détenteur des clés).
        // Le sujet du jeton EST le client : il n'y a pas d'utilisateur derrière.
        // Aucun rôle (null) : un client machine n'hérite d'aucun rôle utilisateur ;
        // sa seule autorité est portée par ses scopes.
        return interfaceServiceClient.signUserToken(
                        client.getClientId(),
                        PROJET_CLIENT_CREDENTIALS,
                        null,
                        client.getClientId(),
                        null,
                        customClaims)
                .map(reponse -> new OAuth2TokenResponse(
                        reponse.getAccessToken(),
                        "Bearer",
                        reponse.getExpiresIn(),
                        scope))
                .doOnSuccess(t -> log.info(
                        "Jeton machine délivré au client {} (scopes : {})",
                        client.getClientId(), scope));
    }

    /**
     * Scopes réellement accordés = demandés ∩ autorisés, ou tous les autorisés
     * si rien n'est demandé.
     *
     * <p>Un scope demandé hors de ceux autorisés échoue en {@code invalid_scope} :
     * le client ne s'octroie jamais un droit que sa fiche ne porte pas.
     * L'ordre des scopes autorisés est préservé (sortie déterministe).
     */
    private String resoudreScopes(String scopesAutorises, String scopeDemande) {
        Set<String> autorises = decouper(scopesAutorises);

        if (scopeDemande == null || scopeDemande.isBlank()) {
            return String.join(" ", autorises);
        }

        List<String> demandes = decouper(scopeDemande).stream().toList();
        for (String demande : demandes) {
            if (!autorises.contains(demande)) {
                throw OAuth2TokenException.invalidScope(
                        "Scope non autorisé pour ce client : " + demande);
            }
        }
        // Conserver l'ordre des autorisés, restreint aux demandés.
        Set<String> accordes = new LinkedHashSet<>(autorises);
        accordes.retainAll(demandes);
        return String.join(" ", accordes);
    }

    /** Découpe une liste de scopes séparés par des espaces (ordre préservé, vides ignorés). */
    private Set<String> decouper(String brut) {
        Set<String> resultat = new LinkedHashSet<>();
        if (brut == null || brut.isBlank()) {
            return resultat;
        }
        for (String part : brut.trim().split("\\s+")) {
            if (!part.isBlank()) {
                resultat.add(part);
            }
        }
        return resultat;
    }
}
