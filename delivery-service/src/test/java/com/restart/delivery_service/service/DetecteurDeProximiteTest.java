package com.restart.delivery_service.service;

import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.StatutLivraison;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La détection « livreur proche », mise à l'épreuve.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * Le seuil (loin = silence), le franchissement unique (le drapeau Redis décide
 * si c'est la première fois), et l'absence de coordonnées (on ne mesure rien).
 * Seuil fixé à 1000 m ; la destination est à (0,0).
 */
@DisplayName("DetecteurDeProximite — seuil et franchissement unique")
class DetecteurDeProximiteTest {

    private SuiviService suivi;
    private NotificationDeJalon jalons;
    private DetecteurDeProximite detecteur;

    private Livraison mission;

    @BeforeEach
    void preparer() {
        suivi = mock(SuiviService.class);
        jalons = mock(NotificationDeJalon.class);
        detecteur = new DetecteurDeProximite(suivi, jalons, 1000.0, 60);

        when(jalons.annoncerProximite(any(Livraison.class))).thenReturn(Mono.empty());

        mission = new Livraison();
        mission.setId(UUID.randomUUID());
        mission.setStatut(StatutLivraison.EN_LIVRAISON);
        mission.setDestLatitude(0.0);
        mission.setDestLongitude(0.0);
    }

    @Test
    @DisplayName("loin du seuil : aucun drapeau, aucune annonce")
    void loinNeNotifiePas() {
        // (0, 1) ~ 111 km de (0,0), bien au-dela de 1000 m.
        detecteur.evaluer(mission, 0.0, 1.0).block();

        verify(suivi, never()).marquerProche(any(UUID.class), any());
        verify(jalons, never()).annoncerProximite(any(Livraison.class));
    }

    @Test
    @DisplayName("proche et première fois : le drapeau est posé, l'annonce part")
    void prochePremiereFoisNotifie() {
        when(suivi.marquerProche(eq(mission.getId()), any())).thenReturn(Mono.just(true));

        // (0, 0.001) ~ 111 m de (0,0), sous le seuil.
        detecteur.evaluer(mission, 0.0, 0.001).block();

        verify(jalons).annoncerProximite(mission);
    }

    @Test
    @DisplayName("proche mais déjà annoncé : le drapeau existe, on se tait")
    void procheDejaAnnonceNeRepetePas() {
        when(suivi.marquerProche(eq(mission.getId()), any())).thenReturn(Mono.just(false));

        detecteur.evaluer(mission, 0.0, 0.001).block();

        verify(jalons, never()).annoncerProximite(any(Livraison.class));
    }

    @Test
    @DisplayName("destination sans coordonnées : rien à mesurer")
    void sansCoordonneesNeFaitRien() {
        mission.setDestLatitude(null);
        mission.setDestLongitude(null);

        detecteur.evaluer(mission, 0.0, 0.001).block();

        verify(suivi, never()).marquerProche(any(UUID.class), any());
        verify(jalons, never()).annoncerProximite(any(Livraison.class));
    }
}
