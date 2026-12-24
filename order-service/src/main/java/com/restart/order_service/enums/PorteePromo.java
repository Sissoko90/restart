package com.restart.order_service.enums;

/**
 * La portee d'un code promo : qui le propose et qui l'absorbe.
 *
 * <ul>
 *   <li>{@link #PLATEFORME} — cree par l'administration Sankadi, applicable a
 *       tout le panier ; <b>Sankadi absorbe</b> la remise (la boutique reste
 *       payee plein) ;</li>
 *   <li>{@link #BOUTIQUE} — demande par une boutique pour sa propre visibilite,
 *       applicable aux seuls articles de cette boutique ; <b>la boutique
 *       absorbe</b> la remise.</li>
 * </ul>
 *
 * <p>Qui absorbe NE touche PAS la decomposition brute d'une commande
 * ({@code articles = commission + du}, invariant verrouille par contrainte) :
 * la remise est figee a part, avec sa source, et le net verse se derive au
 * moment du versement — qui n'existe pas encore.
 */
public enum PorteePromo {
    PLATEFORME,
    BOUTIQUE;

    public static PorteePromo depuis(String valeur) {
        if (valeur == null) {
            throw new IllegalArgumentException("Portee de promo requise");
        }
        return PorteePromo.valueOf(valeur.trim().toUpperCase());
    }
}
