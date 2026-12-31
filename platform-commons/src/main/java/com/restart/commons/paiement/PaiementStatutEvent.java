package com.restart.commons.paiement;

import java.time.Instant;

/**
 * Statut terminal d'un paiement, émis par payment-service.
 *
 * <h2>Un contrat GÉNÉRIQUE, sans domaine</h2>
 *
 * Cet événement ne parle que de paiement : un identifiant de paiement, un
 * statut, et une référence opaque ({@code commandeId}) que l'émetteur recopie
 * telle que l'appelant de confiance la lui a confiée à l'initiation. payment-service
 * ne l'interprète pas — il ne sait pas ce qu'est une commande. C'est le
 * consommateur (order-service) qui la rapproche de son domaine.
 *
 * <p>Le {@code statut} est transporté en chaîne et non en type : l'énumération
 * des statuts vit chez payment-service, et la hisser dans platform-commons
 * obligerait chaque consommateur à en dépendre. Le consommateur ne compare que
 * la valeur qui l'intéresse (« REUSSIE ») ; toute autre valeur le laisse
 * inchangé. Une valeur inconnue d'une version future n'est donc pas une panne.
 *
 * <h2>Ce que le consommateur doit retenir</h2>
 *
 * L'événement constate, il n'ordonne pas. order-service décide lui-même si et
 * comment il réagit : un encaissement réussi fait avancer la commande de
 * {@code A_PAYER} à {@code PAYEE}, le reste est seulement journalisé. La
 * transition reste gouvernée par la machine à états d'order-service, idempotente
 * par verrou optimiste — un même événement rejoué ne paie pas deux fois.
 *
 * @param commandeId  référence opaque confiée à l'initiation (chez order-service,
 *                    l'identifiant de la commande) ; jamais interprétée ici
 * @param paiementId  identifiant du paiement chez payment-service
 * @param statut      statut terminal, en chaîne ({@code REUSSIE}, {@code ECHOUEE},
 *                    {@code EXPIREE}, {@code ANNULEE})
 * @param txnid       référence de transaction du fournisseur, si connue (sinon nul)
 * @param horodatage  instant où le statut terminal a été constaté
 */
public record PaiementStatutEvent(
        String commandeId,
        String paiementId,
        String statut,
        String txnid,
        Instant horodatage
) {

    public static PaiementStatutEvent de(String commandeId, String paiementId,
                                         String statut, String txnid) {
        return new PaiementStatutEvent(commandeId, paiementId, statut, txnid, Instant.now());
    }
}
