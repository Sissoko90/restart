package com.restart.delivery_service.util;

/**
 * La distance à vol d'oiseau entre deux points WGS84, en mètres (haversine).
 *
 * <h2>Pourquoi un calcul local et non un appel à geo</h2>
 *
 * Pour un simple « le livreur approche », une distance à vol d'oiseau suffit, et
 * elle se calcule sans réseau. Appeler le routage de geo à CHAQUE relevé de
 * position (plusieurs par minute, par livraison) serait coûteux et inutile :
 * l'ETA routier a sa place à la demande (écran de suivi), pas dans la boucle
 * d'ingestion. C'est une opération CPU, sans blocage, sûre sur le fil réactif.
 *
 * <p>geo-service garde SA propre version (il possède la géométrie et le routage) ;
 * delivery n'en dépend pas pour ce seul seuil de proximité.
 */
public final class Distance {

    /** Rayon moyen de la Terre, en mètres. */
    private static final double RAYON_TERRE_M = 6_371_000.0;

    private Distance() {
    }

    /**
     * Distance orthodromique (haversine) entre deux points, en mètres.
     *
     * @param lat1 latitude du premier point, en degrés
     * @param lng1 longitude du premier point, en degrés
     * @param lat2 latitude du second point, en degrés
     * @param lng2 longitude du second point, en degrés
     */
    public static double haversineMetres(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                        * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        // a appartient mathématiquement à [0, 1], mais l'erreur flottante peut le
        // pousser très légèrement au-delà pour deux points quasi-antipodaux —
        // alors sqrt(1 - a) devient NaN et contamine la distance. On le ramène
        // dans ses bornes : un garde-fou numérique, invisible dans le cas courant.
        a = Math.min(1d, Math.max(0d, a));
        return RAYON_TERRE_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
