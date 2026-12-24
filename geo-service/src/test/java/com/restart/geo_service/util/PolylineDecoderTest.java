package com.restart.geo_service.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le décodage de polyligne encodée. On vérifie l'algorithme sur l'exemple
 * canonique de Google (précision 1e5), dont les trois points sont connus ; la
 * précision n'étant qu'un diviseur, la correctitude vaut aussi pour le 1e6 de
 * Valhalla. On vérifie aussi qu'une entrée vide ou nulle ne casse rien.
 */
@DisplayName("PolylineDecoder : décodage du tracé encodé")
class PolylineDecoderTest {

    @Test
    @DisplayName("l'exemple canonique Google (1e5) donne les trois points attendus")
    void exempleCanonique() {
        List<double[]> points = PolylineDecoder.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 1e5);

        assertThat(points).hasSize(3);
        assertThat(points.get(0)[0]).isCloseTo(38.5, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(points.get(0)[1]).isCloseTo(-120.2, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(points.get(1)[0]).isCloseTo(40.7, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(points.get(1)[1]).isCloseTo(-120.95, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(points.get(2)[0]).isCloseTo(43.252, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(points.get(2)[1]).isCloseTo(-126.453, org.assertj.core.data.Offset.offset(1e-5));
    }

    @Test
    @DisplayName("entrée vide ou nulle : liste vide, aucune erreur")
    void videOuNulle() {
        assertThat(PolylineDecoder.decode(null, 1e6)).isEmpty();
        assertThat(PolylineDecoder.decode("", 1e6)).isEmpty();
    }

    @Test
    @DisplayName("précision nulle ou négative : liste vide (divisor invalide)")
    void precisionInvalide() {
        assertThat(PolylineDecoder.decode("_p~iF~ps|U", 0)).isEmpty();
        assertThat(PolylineDecoder.decode("_p~iF~ps|U", -1)).isEmpty();
    }
}
