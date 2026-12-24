package com.restart.delivery_service.enums;

/**
 * Le cycle d'adhésion d'un partenaire de livraison.
 *
 * <p>Un compte connecté dépose une demande ({@link #EN_ATTENTE}) ; un
 * administrateur la tranche vers {@link #APPROUVE} ou {@link #REFUSE}. Le statut
 * décrit l'ADHÉSION, pas la disponibilité opérationnelle : un partenaire approuvé
 * se met en pause par {@code actif = FALSE} (il reste APPROUVE mais sort du
 * dispatch), exactement comme un livreur désactivé. La suspension n'est donc pas
 * un statut d'adhésion.
 */
public enum StatutPartenaire {

    /** Demande déposée, en attente de décision de l'administrateur. */
    EN_ATTENTE,

    /** Demande approuvée : le partenaire peut recevoir des offres (si actif). */
    APPROUVE,

    /** Demande refusée. Le motif est rendu au demandeur. */
    REFUSE
}
