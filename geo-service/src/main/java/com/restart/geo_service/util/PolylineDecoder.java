package com.restart.geo_service.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Décode une polyligne encodée (algorithme Google, utilisé par Valhalla) en une
 * suite de points {@code [latitude, longitude]}.
 *
 * <h2>Pourquoi un décodeur ici</h2>
 *
 * Valhalla ne rend pas le tracé d'un itinéraire comme une liste de coordonnées,
 * mais comme une CHAÎNE compacte (« encoded polyline ») : chaque point y est codé
 * en delta du précédent, sur quelques caractères. Pour que la carte dessine la
 * route, il faut la développer. Valhalla encode avec une précision de 1e6 (six
 * décimales), là où Google en utilise 1e5 — d'où le facteur en paramètre.
 *
 * <p>Tolérant : une chaîne vide ou tronquée rend ce qu'elle a pu décoder (liste
 * éventuellement vide) sans lever d'erreur — l'appelant retombe alors sur le
 * tracé en ligne droite, le routage n'étant jamais sur le chemin critique.
 */
public final class PolylineDecoder {

    private PolylineDecoder() {
    }

    /**
     * @param encode    la polyligne encodée (ex. {@code trip.legs[].shape} de Valhalla)
     * @param precision le facteur d'échelle (1e6 pour Valhalla, 1e5 pour Google)
     * @return les points {@code [lat, lng]}, dans l'ordre du tracé
     */
    public static List<double[]> decode(String encode, double precision) {
        List<double[]> points = new ArrayList<>();
        if (encode == null || encode.isEmpty() || precision <= 0) {
            return points;
        }
        int index = 0;
        int len = encode.length();
        int lat = 0;
        int lng = 0;
        while (index < len) {
            int depart = index;
            long[] dLatRes = valeur(encode, index, len);
            index = (int) dLatRes[1];
            // Chaîne tronquée entre latitude et longitude : on s'arrête sur ce
            // qu'on a, sans produire un point bancal.
            if (index <= depart || index >= len) {
                break;
            }
            long[] dLngRes = valeur(encode, index, len);
            index = (int) dLngRes[1];
            lat += (int) dLatRes[0];
            lng += (int) dLngRes[0];
            points.add(new double[] {lat / precision, lng / precision});
        }
        return points;
    }

    /**
     * Lit un entier zigzag à partir de {@code index}. Rend un couple
     * {@code [valeurSignée, indexSuivant]}.
     */
    private static long[] valeur(String encode, int index, int len) {
        int shift = 0;
        int result = 0;
        int b;
        do {
            b = encode.charAt(index++) - 63;
            result |= (b & 0x1f) << shift;
            shift += 5;
        } while (b >= 0x20 && index < len);
        int signe = (result & 1) != 0 ? ~(result >> 1) : (result >> 1);
        return new long[] {signe, index};
    }
}
