package com.restart.auth_service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Identifiants du client OAuth2 de DÉMONSTRATION (flot client_credentials),
 * amorcé au démarrage par {@link OAuthDemoClientSeeder}.
 *
 * <p>Même principe que {@link SuperAdminProperties} : aucune valeur par défaut
 * ici. Si {@code client-id} ou {@code secret} manquent, le seeder ne crée rien.
 * La configuration n'est fournie qu'en DEV ({@code oauth2.demo-client.*}) ; en
 * production, ces clés sont absentes et aucun client démo n'existe — un client
 * au secret connu, lisible dans le dépôt, serait une porte dérobée.
 */
@Component
@ConfigurationProperties(prefix = "oauth2.demo-client")
public class OAuthDemoClientProperties {

    private String clientId;
    private String secret;
    private String scopes = "";
    private String nom = "Client de démonstration";

    /** @return {@code true} si identifiant ET secret sont renseignés. */
    public boolean estConfigure() {
        return estRenseigne(clientId) && estRenseigne(secret);
    }

    private boolean estRenseigne(String valeur) {
        return valeur != null && !valeur.isBlank();
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public String getScopes() {
        return scopes;
    }

    public void setScopes(String scopes) {
        this.scopes = scopes;
    }

    public String getNom() {
        return nom;
    }

    public void setNom(String nom) {
        this.nom = nom;
    }
}
