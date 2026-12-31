package com.restart.order_service.dto.response;

/**
 * Ce que l'acheteur reçoit quand il demande à payer une commande : l'URL vers
 * laquelle le rediriger (page du fournisseur), l'identifiant du paiement, et son
 * statut initial.
 *
 * <p>La commande N'EST PAS encore payée : elle reste {@code A_PAYER}. Le passage
 * à {@code PAYEE} ne surviendra qu'à la confirmation RÉELLE de l'encaissement,
 * publiée par payment-service et consommée par {@code PaiementStatutListener}.
 * Rendre une URL n'avance jamais le statut.
 *
 * @param paiementId identifiant du paiement chez payment-service (suivi/support)
 * @param paymentUrl URL de la page de paiement (redirection du navigateur)
 * @param statut     statut initial du paiement (p. ex. EN_ATTENTE)
 */
public record InitiationPaiementResponse(
        String paiementId,
        String paymentUrl,
        String statut) {
}
