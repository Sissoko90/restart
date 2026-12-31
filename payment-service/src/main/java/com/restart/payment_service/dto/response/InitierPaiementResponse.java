package com.restart.payment_service.dto.response;

import java.util.UUID;

/**
 * Réponse à l'initiation : l'identifiant du paiement, l'URL où rediriger le
 * client (page Orange), et le statut initial. Aucun secret (ni pay_token ni
 * notif_token, qui restent internes).
 */
public record InitierPaiementResponse(
        UUID paymentId,
        String paymentUrl,
        String statut) {
}
