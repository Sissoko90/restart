package com.restart.delivery_service.service;

import com.restart.delivery_service.entities.Affectation;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.repository.AffectationRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Les lectures de l'API partenaire sur leur garde d'accès : une mission d'un
 * autre partenaire rend 404 (IDOR), et une offre dont la mission n'est plus
 * {@code PRETE_RETRAIT} ne s'affiche pas comme acceptable.
 */
@DisplayName("PartnerApiLectureService — portée partenaire et filtrage des offres")
class PartnerApiLectureServiceTest {

    private AffectationRepository affectations;
    private LivraisonRepository livraisons;
    private PartnerApiLectureService service;

    private final UUID partenaireId = UUID.randomUUID();

    @BeforeEach
    void init() {
        affectations = mock(AffectationRepository.class);
        livraisons = mock(LivraisonRepository.class);
        service = new PartnerApiLectureService(affectations, livraisons);
    }

    private Livraison mission(UUID id, UUID proprietaire, StatutLivraison statut) {
        Livraison l = new Livraison();
        l.setId(id);
        l.setPartenaireId(proprietaire);
        l.setStatut(statut);
        return l;
    }

    @Test
    @DisplayName("ma mission est rendue quand elle m'appartient")
    void missionAMoi() {
        UUID missionId = UUID.randomUUID();
        when(livraisons.findById(missionId))
                .thenReturn(Mono.just(mission(missionId, partenaireId, StatutLivraison.EN_LIVRAISON)));

        StepVerifier.create(service.mission(partenaireId, missionId))
                .assertNext(r -> assertThat(r.id()).isEqualTo(missionId))
                .verifyComplete();
    }

    @Test
    @DisplayName("la mission d'un AUTRE partenaire rend 404 (IDOR), jamais 403")
    void missionDUnAutreEst404() {
        UUID missionId = UUID.randomUUID();
        when(livraisons.findById(missionId))
                .thenReturn(Mono.just(mission(missionId, UUID.randomUUID(), StatutLivraison.EN_LIVRAISON)));

        StepVerifier.create(service.mission(partenaireId, missionId))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }

    @Test
    @DisplayName("une mission inexistante rend 404")
    void missionInexistanteEst404() {
        UUID missionId = UUID.randomUUID();
        when(livraisons.findById(missionId)).thenReturn(Mono.empty());

        StepVerifier.create(service.mission(partenaireId, missionId))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }

    @Test
    @DisplayName("une offre dont la mission est PRETE_RETRAIT s'affiche ; sinon non")
    void offreFiltreeSurPreteRetrait() {
        UUID prete = UUID.randomUUID();
        UUID partie = UUID.randomUUID();

        Affectation offrePrete = new Affectation();
        offrePrete.setId(UUID.randomUUID());
        offrePrete.setDeliveryId(prete);
        Affectation offrePartie = new Affectation();
        offrePartie.setId(UUID.randomUUID());
        offrePartie.setDeliveryId(partie);

        when(affectations.offresEnCoursDuPartenaire(partenaireId))
                .thenReturn(Flux.just(offrePrete, offrePartie));
        when(livraisons.findById(prete))
                .thenReturn(Mono.just(mission(prete, partenaireId, StatutLivraison.PRETE_RETRAIT)));
        when(livraisons.findById(partie))
                .thenReturn(Mono.just(mission(partie, partenaireId, StatutLivraison.EN_LIVRAISON)));

        StepVerifier.create(service.offres(partenaireId))
                .expectNextCount(1)
                .verifyComplete();
    }
}
