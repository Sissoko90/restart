package com.restart.order_service.enums;

/**
 * Le type d'un code promo : une baisse en POURCENTAGE ou un montant FIXE.
 *
 * <ul>
 *   <li>{@link #POURCENT} — {@code valeur} est un pourcentage de 1 a 100,
 *       applique au sous-total concerne ;</li>
 *   <li>{@link #FIXE} — {@code valeur} est un montant en unites mineures,
 *       plafonne au sous-total (une remise ne depasse jamais ce qu'on paie).</li>
 * </ul>
 */
public enum TypePromo {
    POURCENT,
    FIXE;

    /** Lit un type sans echouer : valeur absente/inconnue → erreur d'argument. */
    public static TypePromo depuis(String valeur) {
        if (valeur == null) {
            throw new IllegalArgumentException("Type de promo requis");
        }
        return TypePromo.valueOf(valeur.trim().toUpperCase());
    }
}
