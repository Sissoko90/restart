package com.restart.delivery_service.enums;

/**
 * L'état de VALIDATION ADMINISTRATIVE d'un livreur ou d'un véhicule enregistré
 * par un partenaire.
 *
 * <p>Distinct de {@code actif}/{@code etat} (l'exploitation) et de
 * {@code suspendu_par_admin} (la sanction) : {@code statut_validation} dit si
 * l'admin a CONTRÔLÉ les pièces fournies par le partenaire. Une ressource créée
 * par le partenaire démarre {@link #EN_ATTENTE} et ne peut PAS être dispatchée
 * tant qu'elle n'est pas {@link #VALIDE} — on ne laisse pas rouler du non
 * vérifié. Une ressource créée par l'admin est {@link #VALIDE} d'emblée (l'admin
 * EST l'autorité de validation). {@link #REJETE} porte un motif rendu au
 * partenaire pour qu'il corrige et resoumette.
 */
public enum StatutValidation {
    /** Pièces fournies, en attente du contrôle admin. Hors dispatch. */
    EN_ATTENTE,
    /** Contrôlé et accepté par l'admin. Dispatchable (si par ailleurs actif). */
    VALIDE,
    /** Refusé par l'admin (voir {@code motif_rejet}). Hors dispatch. */
    REJETE
}
