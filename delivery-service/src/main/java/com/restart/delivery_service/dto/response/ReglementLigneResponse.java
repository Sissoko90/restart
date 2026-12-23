package com.restart.delivery_service.dto.response;

import java.util.UUID;

/**
 * Vue d'une ligne du grand-livre de règlement (admin).
 */
public record ReglementLigneResponse(
        UUID id,
        UUID deliveryId,
        String beneficiaireType,
        UUID livreurId,
        UUID partenaireId,
        Long montantBrut,
        Long montantBonus,
        Long montantPenalites,
        Long montantNet,
        String devise,
        String statut,
        String reference) {
}
