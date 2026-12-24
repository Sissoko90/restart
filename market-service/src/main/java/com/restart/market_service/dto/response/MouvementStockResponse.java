package com.restart.market_service.dto.response;

import com.restart.market_service.enums.TypeMouvementStock;

import java.time.LocalDateTime;

/**
 * Une ligne d'historique de stock rendue a l'appelant.
 *
 * <p>{@code quantite} est signee (negative = sortie, positive = entree).
 * {@code stockAvant}/{@code stockApres} peuvent etre nuls quand ils n'ont pas
 * ete releves (chemin de reservation).
 */
public record MouvementStockResponse(
        TypeMouvementStock type,
        Integer quantite,
        Integer stockAvant,
        Integer stockApres,
        String motif,
        LocalDateTime createdAt) {
}
