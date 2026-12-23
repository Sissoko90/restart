package com.restart.delivery_service.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Le bonus de proximité du dispatch : la seule logique du classement par distance
 * qui se teste sans Redis ni transaction. {@code bonusProximite} est pure et
 * statique exactement pour ça — le reste de {@code DispatchService} (offres,
 * verrou, machine à états) est couvert par le chemin d'intégration.
 */
@DisplayName("DispatchService — le bonus de proximité")
class DispatchServiceTest {

    private static final double POIDS = 120d;
    private static final double RAYON = 5_000d;
    private static final double EPS = 1e-9;

    @Nested
    @DisplayName("Le barème")
    class Bareme {

        @Test
        @DisplayName("au point de collecte : bonus plein")
        void auPointDeCollecte() {
            assertEquals(POIDS, DispatchService.bonusProximite(0d, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("à mi-rayon : la moitié du bonus")
        void aMiRayon() {
            assertEquals(POIDS / 2d, DispatchService.bonusProximite(RAYON / 2d, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("au rayon : bonus nul")
        void auRayon() {
            assertEquals(0d, DispatchService.bonusProximite(RAYON, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("au-delà du rayon : jamais négatif, reste nul")
        void auDela() {
            assertEquals(0d, DispatchService.bonusProximite(RAYON * 3d, RAYON, POIDS), EPS);
        }
    }

    @Nested
    @DisplayName("Les cas sans proximité")
    class SansProximite {

        @Test
        @DisplayName("distance inconnue (position non fraîche) : aucun bonus")
        void distanceInconnue() {
            assertEquals(0d, DispatchService.bonusProximite(null, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("rayon nul ou négatif : aucun bonus (proximité désactivée)")
        void rayonNul() {
            assertEquals(0d, DispatchService.bonusProximite(100d, 0d, POIDS), EPS);
            assertEquals(0d, DispatchService.bonusProximite(100d, -1d, POIDS), EPS);
        }
    }

    @Test
    @DisplayName("un livreur plus proche a toujours un bonus supérieur")
    void monotonieDecroissante() {
        double proche = DispatchService.bonusProximite(500d, RAYON, POIDS);
        double loin = DispatchService.bonusProximite(3_000d, RAYON, POIDS);
        assertTrue(proche > loin, "500 m doit primer 3000 m");
    }
}
