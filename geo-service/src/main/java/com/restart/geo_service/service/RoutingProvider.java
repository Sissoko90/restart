package com.restart.geo_service.service;

import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Port du routage : distance et temps entre des points. Un adaptateur l'implémente
 * ({@link ValhallaAdapter}) ; le reste du service ne connaît que ce contrat.
 *
 * <h2>Pourquoi un port, et non un appel direct au moteur</h2>
 *
 * Le moteur d'itinéraire (Valhalla) est un choix d'infrastructure remplaçable
 * (OSRM, GraphHopper, un service managé…). L'isoler derrière un port garde ce
 * choix local à l'adaptateur, et permet au reste du module — comme aux tests —
 * de dépendre d'une abstraction stable plutôt que d'un fournisseur.
 *
 * <h2>Toujours une réponse, jamais une erreur de transport</h2>
 *
 * Le routage ASSISTE (estimation de distance/temps), il n'est pas sur le chemin
 * de l'argent. L'implémentation doit donc toujours rendre une matrice complète :
 * si le moteur échoue, elle retombe sur la ligne droite (haversine). L'appelant
 * n'a pas à gérer une panne de routage.
 */
public interface RoutingProvider {

    /** Origine routée par le moteur (Valhalla). */
    String SOURCE_VALHALLA = "VALHALLA";

    /** Origine repli : distance à vol d'oiseau. */
    String SOURCE_HAVERSINE = "HAVERSINE";

    /**
     * Matrice des trajets de chaque source vers chaque cible.
     *
     * @return une grille {@code [source][cible]} de même forme que les entrées :
     *         {@code résultat.get(i).get(j)} = trajet de {@code sources[i]} vers
     *         {@code cibles[j]}. Toujours complète (repli par cellule au besoin).
     */
    Mono<List<List<Trajet>>> matrice(List<Point> sources, List<Point> cibles);

    /** Un point géographique (WGS84). */
    record Point(double lat, double lng) {
    }

    /**
     * Un trajet résolu.
     *
     * @param distanceKm   distance en kilomètres
     * @param dureeMinutes durée estimée en minutes
     * @param source       {@link #SOURCE_VALHALLA} ou {@link #SOURCE_HAVERSINE} —
     *                     traçabilité : savoir si la valeur est routée ou estimée
     */
    record Trajet(double distanceKm, double dureeMinutes, String source) {
    }
}
