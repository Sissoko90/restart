package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.PenaliteRequests.EmettrePenalite;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.entities.Penalite;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.enums.StatutPenalite;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.PenaliteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Les pénalités sur leurs invariants : qui peut en recevoir une, le motif doit
 * être connu, l'annulation est gardée, et le partenaire ne voit que les siennes.
 */
@DisplayName("PenaliteService — émission, annulation et portée propriétaire")
class PenaliteServiceTest {

    private PenaliteRepository penalites;
    private PartenaireRepository partenaires;
    private PenaliteService service;

    @BeforeEach
    void init() {
        penalites = mock(PenaliteRepository.class);
        partenaires = mock(PartenaireRepository.class);
        service = new PenaliteService(penalites, partenaires);
    }

    private Partenaire approuve(UUID id) {
        Partenaire p = new Partenaire();
        p.setId(id);
        p.setAuthUserId("u-rapido");
        p.setStatut(StatutPartenaire.APPROUVE);
        return p;
    }

    private EmettrePenalite corps() {
        return new EmettrePenalite("RETARD_LIVRAISON", 5000L, "XOF", "colis en retard", null);
    }

    @Test
    @DisplayName("l'admin émet une pénalité contre un partenaire approuvé (EMISE, XOF par défaut)")
    void emissionNominale() {
        UUID id = UUID.randomUUID();
        when(partenaires.findById(id)).thenReturn(Mono.just(approuve(id)));
        when(penalites.save(any())).thenAnswer(inv -> {
            Penalite pen = inv.getArgument(0);
            pen.setId(UUID.randomUUID());
            return Mono.just(pen);
        });

        StepVerifier.create(service.emettre(id, corps(), "admin-1"))
                .assertNext(r -> {
                    assertThat(r.motif()).isEqualTo("RETARD_LIVRAISON");
                    assertThat(r.montant()).isEqualTo(5000L);
                    assertThat(r.statut()).isEqualTo(StatutPenalite.EMISE.name());
                    assertThat(r.emisePar()).isEqualTo("admin-1");
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("un motif inconnu est refusé (400) sans rien écrire")
    void motifInconnu() {
        UUID id = UUID.randomUUID();
        EmettrePenalite mauvais = new EmettrePenalite("PAS_UN_MOTIF", 5000L, null, null, null);

        StepVerifier.create(Mono.defer(() -> service.emettre(id, mauvais, "admin-1")))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        verify(penalites, never()).save(any());
    }

    @Test
    @DisplayName("un partenaire inexistant répond 404 et rien n'est écrit")
    void partenaireIntrouvable() {
        UUID id = UUID.randomUUID();
        when(partenaires.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.emettre(id, corps(), "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(penalites, never()).save(any());
    }

    @Test
    @DisplayName("un partenaire non encore approuvé ne peut pas recevoir de pénalité (409)")
    void partenaireNonApprouve() {
        UUID id = UUID.randomUUID();
        Partenaire attente = approuve(id);
        attente.setStatut(StatutPartenaire.EN_ATTENTE);
        when(partenaires.findById(id)).thenReturn(Mono.just(attente));

        StepVerifier.create(service.emettre(id, corps(), "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(penalites, never()).save(any());
    }

    @Test
    @DisplayName("un dossier effacé (RGPD) ne peut plus recevoir de pénalité (409)")
    void partenaireEfface() {
        UUID id = UUID.randomUUID();
        Partenaire efface = approuve(id);
        efface.setAnonymiseLe(LocalDateTime.now());
        when(partenaires.findById(id)).thenReturn(Mono.just(efface));

        StepVerifier.create(service.emettre(id, corps(), "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(penalites, never()).save(any());
    }

    @Test
    @DisplayName("annuler une pénalité déjà annulée (0 ligne, mais existante) répond 409")
    void annulerDejaAnnulee() {
        UUID penId = UUID.randomUUID();
        when(penalites.annuler(penId, "admin-1")).thenReturn(Mono.just(0));
        Penalite deja = new Penalite();
        deja.setId(penId);
        deja.setStatut(StatutPenalite.ANNULEE);
        when(penalites.findById(penId)).thenReturn(Mono.just(deja));

        StepVerifier.create(service.annuler(penId, "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();
    }

    @Test
    @DisplayName("annuler une pénalité inexistante répond 404")
    void annulerIntrouvable() {
        UUID penId = UUID.randomUUID();
        when(penalites.annuler(penId, "admin-1")).thenReturn(Mono.just(0));
        when(penalites.findById(penId)).thenReturn(Mono.empty());

        StepVerifier.create(service.annuler(penId, "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }

    @Test
    @DisplayName("mes pénalités sur un compte non partenaire répondent 404")
    void mesPenalitesHorsPerimetre() {
        when(partenaires.findByAuthUserId("u-inconnu")).thenReturn(Mono.empty());

        StepVerifier.create(service.mesPenalites("u-inconnu", 0, 100))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }
}
