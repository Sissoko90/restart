package com.restart.commons.livraison;

/**
 * Nom de la file des commandes payées à livrer, partagé pour éviter la
 * divergence.
 *
 * <h2>Pourquoi ce contrat vit ICI, et non dans order-service</h2>
 *
 * order-service sait qu'une commande a été encaissée ; il n'a pas à connaître
 * delivery-service, ni même à savoir qu'une livraison existe. Le jour où une
 * commande payée doit produire une livraison, c'est delivery-service qui
 * l'apprend — en consommant cet événement. Poser le contrat dans
 * platform-commons laisse l'émetteur ignorer qui l'écoute : order n'importe
 * jamais delivery.
 *
 * <p>Même motif que {@link com.restart.commons.paiement.PaiementTopics} et
 * {@link com.restart.commons.erasure.ErasureTopics} : un émetteur, des
 * consommateurs qui ne se connaissent pas, un seul nom de file qu'une faute de
 * frappe ne doit pas pouvoir dédoubler en silence.
 */
public final class LivraisonTopics {

    /**
     * Commande encaissée, prête à être acheminée — publiée par order-service (via
     * son outbox, dans la même transaction que le passage {@code PAYEE}),
     * consommée par delivery-service qui crée la livraison. Idempotent côté
     * consommateur (inbox sur l'identifiant de commande).
     */
    public static final String COMMANDE_PAYEE = "order.paid";

    private LivraisonTopics() {
    }
}
