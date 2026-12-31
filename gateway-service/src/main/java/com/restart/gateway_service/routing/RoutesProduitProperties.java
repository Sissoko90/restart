package com.restart.gateway_service.routing;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Les routes PRODUIT de cette passerelle, declarees par le PROJET et non par la
 * base.
 *
 * <h2>Pourquoi cette classe existe</h2>
 *
 * La base (restart-platform) ne doit connaitre aucun projet : ni la place de
 * marche, ni les commandes, ni le service metier d'un autre projet. Les routes
 * de ces services sont donc des DONNEES de configuration, pas du code de la
 * base. Un nouveau projet ajoute ses services en les declarant sous
 * {@code gateway.produit.routes}, sans toucher ni la passerelle ni
 * {@link CheminCible}.
 *
 * <p>Chaque entree est un prefixe public (SANS le {@code /**} final, comme dans
 * {@link CheminCible}) et le nom Consul du service cible :
 *
 * <pre>
 * gateway:
 *   produit:
 *     routes:
 *       - chemin: /api/v1/market
 *         service: market-service
 *       - chemin: /api/v1/admin/market
 *         service: market-service
 * </pre>
 *
 * Les prefixes produit sont resolus APRES les prefixes de base et AVANT le
 * {@code /api/v1/admin} general : un {@code /api/v1/admin/<produit>} part donc
 * vers le bon service, jamais capture par le general.
 */
@ConfigurationProperties(prefix = "gateway.produit")
public record RoutesProduitProperties(List<RouteProduit> routes) {

    public RoutesProduitProperties {
        routes = routes == null ? List.of() : List.copyOf(routes);
    }

    /**
     * @param chemin  prefixe public sans {@code /**} (ex. {@code /api/v1/market})
     * @param service nom Consul du service cible (ex. {@code market-service})
     */
    public record RouteProduit(String chemin, String service) {
    }
}
