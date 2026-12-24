package com.restart.geo_service.service;

import com.restart.commons.resilience.IDisjoncteurSortant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le REPLI haversine de l'adaptateur de routage, sans moteur configuré.
 *
 * <p>Avec {@code routage.valhalla-url} vide, l'adaptateur ne tente aucun appel
 * réseau et calcule la matrice en ligne droite. On vérifie ici que la matrice a
 * la BONNE FORME ({@code [origine][destination]}), que chaque cellule est
 * étiquetée {@code HAVERSINE}, et qu'une destination plus lointaine donne une
 * distance plus grande. Aucun contexte Spring, aucun réseau.
 */
@DisplayName("ValhallaAdapter : repli haversine sans moteur")
class ValhallaAdapterRepliTest {

    /**
     * Disjoncteur neutre : il n'est jamais sollicité dans ce scénario (URL vide
     * = aucun appel protégé), mais l'adaptateur en exige un au constructeur.
     */
    private static final IDisjoncteurSortant DISJONCTEUR_NEUTRE = new IDisjoncteurSortant() {
        @Override
        public <T> Mono<T> proteger(String nom, Mono<T> appel) {
            return appel;
        }

        @Override
        public void declarer(String nom) {
        }
    };

    private ValhallaAdapter adaptateurSansMoteur() {
        return new ValhallaAdapter(DISJONCTEUR_NEUTRE, "", 3, 30.0);
    }

    @Test
    @DisplayName("la matrice a la forme [origines][destinations] et est étiquetée HAVERSINE")
    void formeEtSource() {
        ValhallaAdapter adaptateur = adaptateurSansMoteur();
        List<RoutingProvider.Point> origines = List.of(
                new RoutingProvider.Point(12.6392, -8.0029));
        List<RoutingProvider.Point> cibles = List.of(
                new RoutingProvider.Point(12.6500, -8.0100),
                new RoutingProvider.Point(13.4317, -6.2157));

        List<List<RoutingProvider.Trajet>> grille =
                adaptateur.matrice(origines, cibles).block();

        assertThat(grille).hasSize(1);
        assertThat(grille.get(0)).hasSize(2);
        assertThat(grille.get(0)).allSatisfy(t ->
                assertThat(t.source()).isEqualTo(RoutingProvider.SOURCE_HAVERSINE));
        // Le temps découle de la distance et d'une vitesse positive : jamais négatif.
        assertThat(grille.get(0)).allSatisfy(t -> {
            assertThat(t.distanceKm()).isGreaterThanOrEqualTo(0.0);
            assertThat(t.dureeMinutes()).isGreaterThanOrEqualTo(0.0);
        });
    }

    @Test
    @DisplayName("une destination plus lointaine a une distance plus grande")
    void monotonie() {
        ValhallaAdapter adaptateur = adaptateurSansMoteur();
        List<RoutingProvider.Point> origines = List.of(
                new RoutingProvider.Point(12.6392, -8.0029));
        List<RoutingProvider.Point> cibles = List.of(
                new RoutingProvider.Point(12.6500, -8.0100),   // tout près
                new RoutingProvider.Point(13.4317, -6.2157));   // Ségou, loin

        List<List<RoutingProvider.Trajet>> grille =
                adaptateur.matrice(origines, cibles).block();

        double proche = grille.get(0).get(0).distanceKm();
        double loin = grille.get(0).get(1).distanceKm();
        assertThat(loin).isGreaterThan(proche);
    }

    @Test
    @DisplayName("l'itinéraire sans moteur : ligne droite à deux points, étiquetée HAVERSINE")
    void itineraireRepli() {
        ValhallaAdapter adaptateur = adaptateurSansMoteur();

        RoutingProvider.Itineraire it = adaptateur.itineraire(
                new RoutingProvider.Point(12.6392, -8.0029),
                new RoutingProvider.Point(12.6500, -8.0100)).block();

        assertThat(it).isNotNull();
        assertThat(it.source()).isEqualTo(RoutingProvider.SOURCE_HAVERSINE);
        // Repli = le segment origine → destination, exactement deux points.
        assertThat(it.geometrie()).hasSize(2);
        assertThat(it.geometrie().get(0).lat()).isEqualTo(12.6392);
        assertThat(it.geometrie().get(1).lat()).isEqualTo(12.6500);
        assertThat(it.distanceKm()).isGreaterThan(0.0);
        assertThat(it.dureeMinutes()).isGreaterThanOrEqualTo(0.0);
    }
}
