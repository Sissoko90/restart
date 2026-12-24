package com.restart.delivery_service.dto.response;

import java.time.Instant;

/**
 * L'estimation d'arrivée (ETA) d'une course en cours, pour le suivi temps réel.
 *
 * <p>Calculée à la demande depuis la DERNIÈRE position connue du livreur vers la
 * destination de la mission, via le routage de geo-service. Rendu vide (pas
 * d'objet) tant qu'aucune position n'est arrivée, hors des états de suivi, ou si
 * geo est injoignable — on préfère ne rien afficher à afficher un ETA faux.
 *
 * <p>{@code positionLe} dit de quand date la position qui a servi au calcul :
 * c'est la fraîcheur de l'ETA. Un ETA bâti sur une position de dix minutes n'a
 * pas la même valeur qu'un ETA bâti sur une position de deux secondes, et seul
 * l'horodatage le révèle. {@code source} vaut {@code VALHALLA} (routier réel) ou
 * {@code HAVERSINE} (repli vol d'oiseau quand le moteur routier est absent).
 */
public record EtaResponse(
        double distanceKm,
        double dureeMinutes,
        Instant arriveeEstimee,
        String source,
        Instant positionLe) {
}
