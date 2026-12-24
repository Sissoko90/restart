package com.restart.commons.paiement;

/**
 * Nom de la file des statuts de paiement, partagé pour éviter la divergence.
 *
 * <h2>Pourquoi ce contrat vit ICI, et non dans payment-service</h2>
 *
 * payment-service est AGNOSTIQUE au domaine : il ne connaît ni les commandes, ni
 * aucun projet. Il sait encaisser, et dire qu'un encaissement a abouti ou
 * échoué. Le jour où une commande doit passer à {@code PAYEE} sur un
 * encaissement réussi, c'est order-service qui l'apprend — en consommant cet
 * événement. Poser le contrat dans platform-commons laisse l'émetteur ignorer
 * qui l'écoute : payment-service n'importe jamais order-service.
 *
 * <p>C'est exactement le motif des événements d'effacement
 * ({@link com.restart.commons.erasure.ErasureTopics}) : un émetteur, des
 * consommateurs qui ne se connaissent pas, un seul nom de file qu'une faute de
 * frappe ne doit pas pouvoir dédoubler en silence.
 */
public final class PaiementTopics {

    /**
     * Statut terminal d'un paiement — publié par payment-service dès qu'un
     * paiement atteint un état définitif (réussi, échoué, expiré, annulé),
     * consommé par les services qui corrèlent le paiement à leur domaine
     * (order-service fait avancer la commande sur un encaissement réussi).
     */
    public static final String PAIEMENT_STATUT = "paiement.statut";

    private PaiementTopics() {
    }
}
