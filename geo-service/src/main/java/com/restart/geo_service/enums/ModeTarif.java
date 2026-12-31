package com.restart.geo_service.enums;

/**
 * Comment une zone calcule son frais de livraison.
 *
 * <ul>
 *   <li>{@link #FORFAIT} — un montant fixe, quelle que soit la distance
 *       (c'est {@code frais_livraison}). Le seul mode calculable SANS origine.</li>
 *   <li>{@link #PAR_KM} — une base ({@code frais_livraison}) plus un prix au
 *       kilomètre ({@code prix_km}) multiplié par la distance boutique→client,
 *       borné entre {@code frais_min} et {@code frais_max} s'ils sont posés.</li>
 *   <li>{@link #PALIERS} — un frais fixe par tranche de distance
 *       ({@code zone_palier}) ; la tranche qui contient la distance l'emporte.</li>
 * </ul>
 *
 * <p>{@code PAR_KM} et {@code PALIERS} exigent une ORIGINE (la position de la
 * boutique) pour mesurer la distance. Sans origine, la résolution retombe sur le
 * forfait de la zone — jamais un frais nul trompeur.
 */
public enum ModeTarif {
    FORFAIT,
    PAR_KM,
    PALIERS;

    /** Tolérant : une valeur inconnue (ou nulle) retombe sur le forfait. */
    public static ModeTarif depuis(String valeur) {
        if (valeur == null) {
            return FORFAIT;
        }
        try {
            return ModeTarif.valueOf(valeur.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return FORFAIT;
        }
    }
}
