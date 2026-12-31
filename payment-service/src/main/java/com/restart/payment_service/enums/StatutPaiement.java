package com.restart.payment_service.enums;

/**
 * Cycle de vie d'un paiement, aligné sur les statuts des fournisseurs.
 *
 * <p>Orange Web Pay rend INITIATED/PENDING/EXPIRED/SUCCESS/FAILED ; on y ajoute
 * ANNULEE (l'utilisateur revient par la cancel_url). Un paiement n'est REUSSIE
 * que confirmé par le fournisseur (jamais sur la seule foi d'un webhook).
 */
public enum StatutPaiement {
    INITIEE,
    EN_ATTENTE,
    REUSSIE,
    ECHOUEE,
    EXPIREE,
    ANNULEE
}
