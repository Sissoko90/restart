package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.PartenaireFlotteRequests.MajLivreurDuPartenaire;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La flotte en libre-service partenaire sur ses invariants de sécurité : un
 * partenaire non approuvé/suspendu est éconduit, on ne touche que SES ressources
 * (404 sinon), et une suspension administrative n'est pas contournable depuis le
 * portail. La CRÉATION d'un livreur ne vit plus ici (voir
 * {@link InvitationLivreurServiceTest}).
 */
@DisplayName("PartenaireFlotteService — portée et suspension admin")
class PartenaireFlotteServiceTest {

    private PartenaireRepository partenaires;
    private LivreurRepository livreurs;
    private VehiculeRepository vehicules;
    private FleetService flotte;
    private PartenaireFlotteService service;

    private final UUID partId = UUID.randomUUID();

    @BeforeEach
    void init() {
        partenaires = mock(PartenaireRepository.class);
        livreurs = mock(LivreurRepository.class);
        vehicules = mock(VehiculeRepository.class);
        flotte = mock(FleetService.class);
        service = new PartenaireFlotteService(partenaires, livreurs, vehicules, flotte);
    }

    private Partenaire partenaire(StatutPartenaire statut, boolean actif) {
        Partenaire p = new Partenaire();
        p.setId(partId);
        p.setAuthUserId("u-part");
        p.setStatut(statut);
        p.setActif(actif);
        return p;
    }

    @Test
    @DisplayName("une adhésion non approuvée ne gère pas sa flotte (404)")
    void partenaireEnAttenteRefuse() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.EN_ATTENTE, false)));

        StepVerifier.create(service.mesVehicules("u-part"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }

    @Test
    @DisplayName("modifier un livreur qui n'est pas le sien ne touche rien et répond 404")
    void modifierLivreurPasLeSien() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID autre = UUID.randomUUID();
        // UPDATE gardé WHERE partenaire_id = le mien → 0 ligne (c'est celui d'un autre).
        when(livreurs.majExploitationDuPartenaire(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Mono.just(0));

        MajLivreurDuPartenaire req = new MajLivreurDuPartenaire("Awa", null, null, null, null);

        StepVerifier.create(service.modifierLivreur("u-part", autre, req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(flotte, never()).voirLivreur(any());
    }

    @Test
    @DisplayName("réactiver un livreur suspendu par un admin échoue (0 ligne → 404)")
    void reactiverLivreurSuspenduParAdminRefuse() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID id = UUID.randomUUID();
        // La garde SQL (AND (:actif = FALSE OR suspendu_par_admin = FALSE)) rend 0 ligne.
        when(livreurs.definirActifDuPartenaire(any(), any(), anyBoolean()))
                .thenReturn(Mono.just(0));

        StepVerifier.create(service.definirActifLivreur("u-part", id, true))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(flotte, never()).voirLivreur(any());
    }
}
