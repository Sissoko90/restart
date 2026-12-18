package com.restart.order_service.enums;

/**
 * Le statut d'un code promo dans le circuit de publication.
 *
 * <ul>
 *   <li>{@link #DEMANDE} — une boutique a propose un code ; il n'est PAS encore
 *       publie ni utilisable. En attente de l'administration Sankadi ;</li>
 *   <li>{@link #APPROUVE} — publie : visible a l'accueil (si marque public) et
 *       utilisable au panier, dans sa fenetre. Un code PLATEFORME cree par
 *       l'admin nait directement APPROUVE ;</li>
 *   <li>{@link #REFUSE} — l'administration a refuse la demande ; le motif est
 *       conserve pour la boutique.</li>
 * </ul>
 */
public enum StatutPromo {
    DEMANDE,
    APPROUVE,
    REFUSE;

    public static StatutPromo depuis(String valeur) {
        if (valeur == null) {
            throw new IllegalArgumentException("Statut de promo requis");
        }
        return StatutPromo.valueOf(valeur.trim().toUpperCase());
    }
}
