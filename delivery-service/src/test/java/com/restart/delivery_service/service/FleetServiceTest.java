package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.FleetRequests.LivreurUpdate;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.enums.TypePrestation;
import com.restart.delivery_service.exception.DeliveryException;
import org.springframework.web.server.ResponseStatusException;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La gestion de flotte sur ses invariants : un compte ne devient livreur qu'UNE
 * fois, et on n'agit pas sur un livreur absent.
 */
@DisplayName("FleetService — unicité du compte et portée")
class FleetServiceTest {

    private LivreurRepository livreurs;
    private VehiculeRepository vehicules;
    private FleetService service;

    @BeforeEach
    void init() {
        livreurs = mock(LivreurRepository.class);
        vehicules = mock(VehiculeRepository.class);
        service = new FleetService(livreurs, vehicules);
    }

    private LivreurCreate creation(String authUserId) {
        return new LivreurCreate(authUserId, "Moussa Traoré", null, "+22370000001",
                null, null, null, null, TypePrestation.INTERNAL_FLEET, null, null, null, 3, null,
                null, null);
    }

    @Test
    @DisplayName("un compte déjà livreur est refusé (409) et rien n'est écrit")
    void compteDejaLivreur() {
        when(livreurs.existsByAuthUserId("u-moussa")).thenReturn(Mono.just(true));

        StepVerifier.create(service.creerLivreur(creation("u-moussa")))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(livreurs, never()).save(any());
    }

    @Test
    @DisplayName("un nouveau livreur est actif, charge à zéro, et projeté avec son id")
    void creationNeuve() {
        when(livreurs.existsByAuthUserId("u-awa")).thenReturn(Mono.just(false));
        when(livreurs.save(any())).thenAnswer(inv -> {
            Livreur l = inv.getArgument(0);
            l.setId(UUID.randomUUID());
            return Mono.just(l);
        });

        StepVerifier.create(service.creerLivreur(creation("u-awa")))
                .assertNext(d -> {
                    assertThat(d.id()).isNotNull();
                    assertThat(d.authUserId()).isEqualTo("u-awa");
                    assertThat(d.actif()).isTrue();
                    assertThat(d.chargeCourante()).isZero();
                    assertThat(d.capaciteMax()).isEqualTo(3);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("modifier un livreur absent répond 404")
    void modifierAbsent() {
        UUID id = UUID.randomUUID();
        when(livreurs.majExploitation(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Mono.just(0));
        when(livreurs.findById(id)).thenReturn(Mono.empty());

        LivreurUpdate maj = new LivreurUpdate("Awa", null, null, null, null, null, null,
                TypePrestation.INTERNAL_FLEET, null, null, null, null, null, null, null);

        StepVerifier.create(service.modifierLivreur(id, maj))
                .expectErrorSatisfies(e -> assertThat(((DeliveryException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(livreurs, never()).save(any());
    }

    @Test
    @DisplayName("un livreur effacé (RGPD) ne se modifie plus : 409, pas de réécriture")
    void modifierEfface() {
        UUID id = UUID.randomUUID();
        // L'UPDATE gardé (anonymise_le IS NULL) ne touche aucune ligne,
        // mais la ligne existe encore (conservée pour la comptabilité).
        when(livreurs.majExploitation(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Mono.just(0));
        Livreur efface = new Livreur();
        efface.setId(id);
        efface.setAuthUserId("u-efface");
        when(livreurs.findById(id)).thenReturn(Mono.just(efface));

        LivreurUpdate maj = new LivreurUpdate("Nom réécrit", null, "+22399999999", null, null, null, null,
                TypePrestation.INTERNAL_FLEET, null, null, null, null, null, null, null);

        StepVerifier.create(service.modifierLivreur(id, maj))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(livreurs, never()).save(any());
    }
}
