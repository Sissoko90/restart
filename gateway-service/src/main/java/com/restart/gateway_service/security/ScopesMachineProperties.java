package com.restart.gateway_service.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Règles d'application des SCOPES aux jetons « machine à machine ».
 *
 * <h2>Pourquoi en configuration, et non en dur</h2>
 *
 * Quelles routes exigent quel scope relève de la POLITIQUE, pas de la base :
 * chaque projet décide ce qu'un jeton machine peut atteindre. Les règles sont
 * donc des données, déclarées sous {@code gateway.oauth2.scopes} :
 *
 * <pre>
 * gateway:
 *   oauth2:
 *     scopes:
 *       - methode: GET
 *         chemin: /api/v1/market/produits
 *         scope: market:read
 * </pre>
 *
 * <h2>Lecture : refus par défaut pour les jetons machine</h2>
 *
 * {@code ScopeMachineWebFilter} n'autorise un jeton machine QUE sur une route
 * couverte par une règle dont il porte le scope. Une route sans règle est
 * refusée aux jetons machine : un jeton de système n'a aucune raison de parcourir
 * la surface utilisateur générale. Les jetons d'utilisateurs ne sont jamais
 * concernés par ces règles.
 */
@ConfigurationProperties(prefix = "gateway.oauth2")
public record ScopesMachineProperties(List<RegleScope> scopes) {

    public ScopesMachineProperties {
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
    }

    /**
     * @param methode méthode HTTP exigée (ex. {@code GET}), ou {@code null}/vide
     *                pour toute méthode
     * @param chemin  préfixe de chemin couvert (comparé par segment entier,
     *                ex. {@code /api/v1/market/produits})
     * @param scope   scope requis sur ce couple méthode+chemin (ex. {@code market:read})
     */
    public record RegleScope(String methode, String chemin, String scope) {
    }
}
