package com.restart.delivery_service.dto.response;

import com.restart.delivery_service.enums.StatutLivraison;

/**
 * Une mission en cours vue de la carte « toutes missions » de la console.
 *
 * <p>Version ALLÉGÉE de {@link SuiviResponse} pour une vue d'ENSEMBLE : on veut
 * poser chaque mission sur une seule carte, pas tout son détail. On garde donc
 * l'essentiel — l'identité ({@code deliveryId}, {@code reference}), l'état
 * ({@code statut}), la dernière position du livreur et la destination — et on
 * laisse de côté l'ETA et la piste, trop coûteux à calculer pour chaque point
 * d'un écran qui n'affiche que des pastilles. Le détail (ETA, trajet) reste à un
 * clic, via l'agrégat de suivi d'UNE mission.
 *
 * <p>{@code position} et {@code destination} sont NULS quand aucune coordonnée
 * n'est connue (pas encore de relevé, ou vendeur sans point) : la carte n'affiche
 * alors que les missions qu'elle peut situer.
 */
public record SuiviActifResponse(
        java.util.UUID deliveryId,
        String reference,
        StatutLivraison statut,
        PositionResponse position,
        SuiviResponse.Destination destination,
        java.util.UUID livreurId) {
}
