package com.restart.commons.livraison;

import java.time.Instant;

/**
 * Le statut d'une livraison a changé, et ce changement doit faire avancer la
 * COMMANDE correspondante.
 *
 * <h2>Pourquoi cet événement</h2>
 *
 * Une commande ne devient {@code EXPEDIEE} puis {@code LIVREE} que lorsque la
 * livraison le constate réellement : le départ en tournée et la remise prouvée
 * par code (OTP). Sans ce signal, la commande restait bloquée en amont et
 * l'acheteur ne pouvait jamais demander de retour (la fenêtre de retour s'ouvre
 * à la livraison). delivery-service émet donc ici, order-service consomme et
 * fait avancer la commande.
 *
 * <h2>Le statut est une CHAÎNE du contrat, pas une énumération partagée</h2>
 *
 * {@code statut} reprend, en chaîne, le nom de l'état de livraison concerné
 * ({@code EN_LIVRAISON}, {@code LIVREE}). order-service le traduit lui-même en
 * état de commande : hisser l'énumération de delivery dans le commun créerait
 * le couplage que l'événement existe justement pour éviter. order ignore tout
 * autre statut qu'il ne sait pas traduire.
 *
 * <p>Les identifiants sont des chaînes opaques (même choix que
 * {@link com.restart.commons.paiement.PaiementStatutEvent} et
 * {@link CommandePayeeEvent}) : le contrat ne couple pas les services à un type
 * d'identifiant.
 *
 * @param commandeId    identifiant de la commande à faire avancer (opaque)
 * @param livraisonId   identifiant de la livraison à l'origine (traçabilité)
 * @param statut        le statut de livraison atteint : {@code EN_LIVRAISON} ou
 *                      {@code LIVREE}
 * @param horodatage    instant du changement d'état de la livraison
 */
public record LivraisonStatutEvent(
        String commandeId,
        String livraisonId,
        String statut,
        Instant horodatage
) {

    /** Les deux statuts de livraison qui font avancer la commande. */
    public static final String EN_LIVRAISON = "EN_LIVRAISON";
    public static final String LIVREE = "LIVREE";
}
