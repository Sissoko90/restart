package com.restart.delivery_service.dto.response;

import java.time.Instant;

/**
 * Un point de la piste de pain (breadcrumb) : là où le livreur est passé.
 *
 * <p>La piste est la suite des positions récentes, pour que la carte trace le
 * chemin PARCOURU et pas seulement le point courant. On n'en garde que le
 * minimum utile au tracé — latitude, longitude, et l'instant du relevé posé par
 * le serveur ({@code majLe}). Pas de cap, de vitesse ni de précision : ces
 * télémétries n'ont de sens que pour la position de l'instant, pas pour un
 * chemin. Un point léger, répété quelques dizaines de fois, reste peu coûteux à
 * stocker et à transporter.
 */
public record PointTrace(
        double latitude,
        double longitude,
        Instant majLe) {
}
