package com.restart.delivery_service.enums;

/**
 * Le cycle d'une offre d'affectation à un livreur / partenaire.
 *
 * <p>Une offre est TEMPORAIRE : elle porte une échéance ({@code expire_le}).
 * Passée l'échéance sans acceptation, un balayeur la marque {@link #EXPIREE} et
 * la mission retourne dans le vivier dispatchable. L'acceptation est protégée
 * par un verrou optimiste (anti-double-affectation) : une seule offre d'une
 * mission peut passer {@link #ACCEPTEE}.
 */
public enum StatutAffectation {

    /** Proposée, en attente de réponse du livreur / partenaire. */
    OFFERTE,

    /** Acceptée : la mission passe {@code AFFECTEE}. */
    ACCEPTEE,

    /** Refusée explicitement par le destinataire de l'offre. */
    REFUSEE,

    /** Échéance dépassée sans réponse : le balayeur la clôt. */
    EXPIREE
}
