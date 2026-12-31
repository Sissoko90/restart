package com.restart.payment_service.enums;

/**
 * Codes d'erreur métier du paiement.
 *
 * <p>Convention partagée avec le reste de la plateforme : un code dont le NOM
 * contient {@code INDISPONIBLE} est traité comme une indisponibilité du
 * fournisseur — c'est ce que le disjoncteur compte comme un échec, et ce que le
 * {@code GlobalExceptionHandler} rend en 503. Un refus métier (fournisseur
 * inactif, montant hors bornes, refus du fournisseur) n'ouvre PAS le disjoncteur :
 * il prouve que la dépendance a répondu.
 */
public enum CodeErreurPaiement {
    /** Le fournisseur n'a pas répondu (transport, délai, 5xx). -> 503, compte pour le disjoncteur. */
    FOURNISSEUR_INDISPONIBLE,
    /** Le fournisseur demandé n'est pas actif (ou ses secrets sont absents). -> 409. */
    FOURNISSEUR_INACTIF,
    /** Montant hors des bornes du fournisseur. -> 400. */
    MONTANT_HORS_BORNES,
    /** Le fournisseur a refusé l'initiation (clé marchande, devise, etc.). -> 422. */
    INITIATION_REFUSEE,
    /** Paiement inconnu. -> 404. */
    PAIEMENT_INTROUVABLE
}
