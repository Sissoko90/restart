package com.restart.geo_service.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

/**
 * La distance à vol d'oiseau : le repli du routage quand aucun moteur n'est là.
 */
@DisplayName("Haversine : distance orthodromique")
class HaversineTest {

    @Test
    @DisplayName("deux points identiques sont à distance nulle")
    void memePoint() {
        assertThat(Haversine.distanceKm(12.6392, -8.0029, 12.6392, -8.0029))
                .isCloseTo(0.0, offset(1e-6));
    }

    @Test
    @DisplayName("la distance est symétrique")
    void symetrie() {
        double ab = Haversine.distanceKm(12.6392, -8.0029, 13.4317, -6.2157);
        double ba = Haversine.distanceKm(13.4317, -6.2157, 12.6392, -8.0029);
        assertThat(ab).isCloseTo(ba, offset(1e-9));
    }

    @Test
    @DisplayName("Bamako→Ségou est de l'ordre de 200 km")
    void ordreDeGrandeur() {
        // Grand-cercle Bamako (12.64, -8.00) ↔ Ségou (13.43, -6.22) ≈ 210 km.
        // La borne est large : on vérifie l'ORDRE de grandeur, pas une géodésie fine.
        double km = Haversine.distanceKm(12.6392, -8.0029, 13.4317, -6.2157);
        assertThat(km).isBetween(150.0, 260.0);
    }

    @Test
    @DisplayName("un degré de latitude vaut environ 111 km")
    void degreDeLatitude() {
        double km = Haversine.distanceKm(0.0, 0.0, 1.0, 0.0);
        assertThat(km).isCloseTo(111.2, offset(1.0));
    }
}
