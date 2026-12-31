package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.PositionRequest;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.repository.LivraisonRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Les actions entrantes du partenaire sur leur garde d'accès : on n'agit que sur
 * SES missions (404 hors périmètre, jamais 403), et une position n'est acceptée
 * que pendant la course (409 sinon).
 */
@DisplayName("PartnerApiActionService — portée IDOR et fenêtre de suivi")
class PartnerApiActionServiceTest {

    private LivraisonRepository livraisons;
    private MachineDeLivraison machine;
    private DispatchService dispatch;
    private PreuveService preuves;
    private SuiviService suivi;
    private DetecteurDeProximite proximite;
    private PartnerApiActionService service;

    private final UUID partenaireId = UUID.randomUUID();

    @BeforeEach
    void init() {
        livraisons = mock(LivraisonRepository.class);
        machine = mock(MachineDeLivraison.class);
        dispatch = mock(DispatchService.class);
        preuves = mock(PreuveService.class);
        suivi = mock(SuiviService.class);
        proximite = mock(DetecteurDeProximite.class);
        service = new PartnerApiActionService(livraisons, machine, dispatch, preuves, suivi, proximite);
    }

    private Livraison mission(UUID id, UUID proprietaire, StatutLivraison statut) {
        Livraison l = new Livraison();
        l.setId(id);
        l.setPartenaireId(proprietaire);
        l.setStatut(statut);
        return l;
    }

    private PositionRequest position() {
        return new PositionRequest(12.63, -8.0, null, null, null);
    }

    @Test
    @DisplayName("collecter la mission d'un AUTRE partenaire rend 404, sans toucher la machine")
    void collecterHorsPerimetreEst404() {
        UUID missionId = UUID.randomUUID();
        when(livraisons.findById(missionId))
                .thenReturn(Mono.just(mission(missionId, UUID.randomUUID(), StatutLivraison.AFFECTEE)));

        StepVerifier.create(service.collecter(partenaireId, missionId))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("collecter MA mission fait avancer en COLLECTEE au titre LIVREUR")
    void collecterMaMission() {
        UUID missionId = UUID.randomUUID();
        Livraison m = mission(missionId, partenaireId, StatutLivraison.AFFECTEE);
        when(livraisons.findById(missionId)).thenReturn(Mono.just(m));
        when(machine.faireAvancer(any(), eq(StatutLivraison.COLLECTEE), any(),
                eq(RoleDeTransition.LIVREUR), any()))
                .thenReturn(Mono.just(mission(missionId, partenaireId, StatutLivraison.COLLECTEE)));

        StepVerifier.create(service.collecter(partenaireId, missionId))
                .assertNext(r -> assertThat(r.id()).isEqualTo(missionId))
                .verifyComplete();
    }

    @Test
    @DisplayName("signaler une position hors course rend 409, sans écrire la position")
    void positionHorsCourseEst409() {
        UUID missionId = UUID.randomUUID();
        when(livraisons.findById(missionId))
                .thenReturn(Mono.just(mission(missionId, partenaireId, StatutLivraison.CREEE)));

        StepVerifier.create(service.signalerPosition(partenaireId, missionId, position()))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(suivi, never()).ecrire(any(), any());
    }

    @Test
    @DisplayName("signaler une position en course l'écrit puis évalue la proximité")
    void positionEnCourse() {
        UUID missionId = UUID.randomUUID();
        when(livraisons.findById(missionId))
                .thenReturn(Mono.just(mission(missionId, partenaireId, StatutLivraison.EN_LIVRAISON)));
        when(suivi.ecrire(eq(missionId), any())).thenReturn(Mono.empty());
        when(proximite.evaluer(any(), eq(12.63), eq(-8.0))).thenReturn(Mono.empty());

        StepVerifier.create(service.signalerPosition(partenaireId, missionId, position()))
                .verifyComplete();

        verify(suivi).ecrire(eq(missionId), any());
        verify(proximite).evaluer(any(), eq(12.63), eq(-8.0));
    }

    @Test
    @DisplayName("accepter délègue au chemin partenaire du dispatch")
    void accepterDelegue() {
        UUID affectationId = UUID.randomUUID();
        UUID missionId = UUID.randomUUID();
        when(dispatch.accepterPartenaire(affectationId, partenaireId))
                .thenReturn(Mono.just(mission(missionId, partenaireId, StatutLivraison.AFFECTEE)));

        StepVerifier.create(service.accepter(partenaireId, affectationId))
                .assertNext(r -> assertThat(r.id()).isEqualTo(missionId))
                .verifyComplete();

        verify(dispatch).accepterPartenaire(affectationId, partenaireId);
    }
}
