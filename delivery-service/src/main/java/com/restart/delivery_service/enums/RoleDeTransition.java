package com.restart.delivery_service.enums;

/**
 * À quel titre une transition d'état a été demandée.
 *
 * <h2>Le rôle compte autant que l'identité</h2>
 *
 * La même personne peut être livreuse sur une mission et administratrice sur une
 * autre. C'est le rôle EXERCÉ qui légitime la transition, et c'est lui que le
 * registre {@code delivery_statut_historique} garde : savoir qu'une personne a
 * marqué une livraison « échouée » ne dit pas si elle l'a fait comme livreur ou
 * comme arbitre de Sankadi, et les deux n'engagent pas la même responsabilité.
 * Même convention que {@code order-service.RoleDeTransition}.
 */
public enum RoleDeTransition {

    /** L'acheteur (destinataire) : il ne pilote pas la mission, il la consulte. */
    ACHETEUR,

    /** La boutique : déclare le colis prêt. */
    BOUTIQUE,

    /** Le livreur / prestataire : accepte, collecte, achemine, remet. */
    LIVREUR,

    /** L'administration Sankadi : dispatch manuel, surcharges restreintes. */
    ADMIN,

    /**
     * Le balayeur périodique et les événements entrants : création sur
     * {@code order.paid}, expiration d'une offre d'affectation.
     *
     * <p>Distinct d'{@code ADMIN} : personne ne l'a décidé, et un audit doit
     * pouvoir séparer ce qu'un humain a voulu de ce qu'une échéance a produit.
     */
    SYSTEME
}
