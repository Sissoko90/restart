package com.restart.payment_service.dto.response;

import com.restart.payment_service.entity.Payment;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Vue d'un paiement rendue au propriétaire (polling de repli) : jamais de
 * pay_token/notif_token (internes au fournisseur).
 */
public record PaiementStatutResponse(
        UUID id,
        String commandeId,
        String provider,
        BigDecimal montant,
        String devise,
        String statut,
        String txnid) {

    public static PaiementStatutResponse de(Payment p) {
        return new PaiementStatutResponse(
                p.getId(), p.getCommandeId(), p.getProvider(),
                p.getMontant(), p.getDevise(), p.getStatut(), p.getTxnid());
    }
}
