package com.restart.payment_service.enums;

/**
 * Les fournisseurs de paiement connus de la plateforme.
 *
 * <p>Le code est agnostique au projet : un déploiement ACTIVE les fournisseurs
 * qu'il a configurés (secrets présents) depuis l'espace admin. L'ajout d'un
 * fournisseur se fait ici + une implémentation de {@code IFournisseurDePaiement}.
 */
public enum CodeFournisseur {
    ORANGE_MONEY,
    MOOV,
    STRIPE
}
