package com.restart.gateway_service.routing;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Charge les routes produit de la config dans {@link CheminCible} au demarrage.
 *
 * <p>{@link CheminCible} est statique (lu sans etat par le filtre de signature,
 * le filtre de maintenance et le routeur). Ce composant est le SEUL point qui y
 * injecte les prefixes produit, une fois, a la construction du contexte — donc
 * avant toute requete. L'ordre de la liste de config est conserve.
 *
 * <p>Si {@code gateway.produit.routes} est absent (cas de la base pure), la
 * liste est vide et {@link CheminCible} ne connait aucun prefixe produit.
 */
@Component
public class EnregistreurRoutesProduit {

    public EnregistreurRoutesProduit(RoutesProduitProperties proprietes) {
        Map<String, String> routes = new LinkedHashMap<>();
        for (RoutesProduitProperties.RouteProduit route : proprietes.routes()) {
            routes.put(route.chemin(), route.service());
        }
        CheminCible.enregistrerRoutesProduit(routes);
    }
}
