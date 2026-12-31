package com.restart.geo_service.util;

/**
 * Distance orthodromique (« à vol d'oiseau ») entre deux points, en kilomètres.
 *
 * <p>C'est le REPLI du routage : quand aucun moteur d'itinéraire (Valhalla) n'est
 * configuré ou qu'il est en panne, on sert la ligne droite plutôt que de refuser.
 * Elle sous-estime la distance routière, d'où un caractère toujours INDICATIF —
 * le frais facturé reste calculé par les zones, jamais par cette estimation.
 *
 * <p>Pur calcul CPU, court (quelques opérations trigonométriques) : utilisable
 * sur le fil réactif même pour une matrice de quelques centaines de cellules.
 */
public final class Haversine {

    /** Rayon moyen de la Terre (IUGG), en kilomètres. */
    private static final double RAYON_TERRE_KM = 6371.0088;

    private Haversine() {
    }

    public static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2);
        double sinLng = Math.sin(dLng / 2);
        double a = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return RAYON_TERRE_KM * c;
    }
}
