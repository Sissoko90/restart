package com.restart.order_service.enums;

/**
 * Le canal par lequel une ligne a ete achetee.
 *
 * <p>Decide par market-service au moment de la reservation (il est seul a
 * connaitre les regles de tarif), puis fige sur la ligne de commande. Le relire
 * apres coup serait faux : la variante peut avoir change de prix, de minimum de
 * gros ou d'ouverture depuis l'achat.
 *
 * <ul>
 *   <li>{@link #DETAIL} — prix de detail (particulier, ou pro sous le minimum
 *       de gros dans son pays) ;</li>
 *   <li>{@link #GROS} — prix de gros (pro, article ouvert au gros, quantite au
 *       moins egale au minimum).</li>
 * </ul>
 */
public enum CanalVente {
    DETAIL,
    GROS;

    /**
     * Lit un canal transmis par market-service sans jamais echouer : une valeur
     * absente, vide ou inconnue retombe sur {@link #DETAIL}, le canal par defaut
     * (et celui des lignes anterieures a l'ajout du champ).
     */
    public static CanalVente depuis(String valeur) {
        if (valeur == null) {
            return DETAIL;
        }
        try {
            return CanalVente.valueOf(valeur.trim().toUpperCase());
        } catch (IllegalArgumentException inconnu) {
            return DETAIL;
        }
    }
}
