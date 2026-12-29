package com.restart.delivery_service.service;

import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivreurRepository;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La validation administrative sur ses invariants : un UPDATE qui touche une ligne
 * projette la ressource à jour ; zéro ligne (introuvable / anonymisée) rend 404 et
 * n'appelle pas la projection ; le motif de rejet est bien transmis.
 */
@DisplayName("ValidationFlotteService — valider/rejeter livreur & véhicule")
class ValidationFlotteServiceTest {

    private LivreurRepository livreurs;
    private VehiculeRepository vehicules;
    private FleetService flotte;
    private ValidationFlotteService service;

    @BeforeEach
    void init() {
        livreurs = mock(LivreurRepository.class);
        vehicules = mock(VehiculeRepository.class);
        flotte = mock(FleetService.class);
        service = new ValidationFlotteService(livreurs, vehicules, flotte);
    }

    @Test
    @DisplayName("valider un livreur présent (1 ligne) projette la fiche à jour")
    void validerLivreurOk() {
        UUID id = UUID.randomUUID();
        when(livreurs.validerLivreur(id, "admin-1")).thenReturn(Mono.just(1));
        // La projection est mockée (stand-in) : on vérifie qu'elle est bien appelée.
        when(flotte.voirLivreur(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.validerLivreur(id, "admin-1")).verifyComplete();

        verify(flotte).voirLivreur(id);
    }

    @Test
    @DisplayName("valider un livreur absent (0 ligne) rend 404 et ne projette pas")
    void validerLivreurAbsent() {
        UUID id = UUID.randomUUID();
        when(livreurs.validerLivreur(id, "admin-1")).thenReturn(Mono.just(0));

        StepVerifier.create(service.validerLivreur(id, "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((DeliveryException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(flotte, never()).voirLivreur(any());
    }

    @Test
    @DisplayName("rejeter un véhicule transmet le motif et projette la fiche")
    void rejeterVehiculeOk() {
        UUID id = UUID.randomUUID();
        when(vehicules.rejeterVehicule(id, "admin-1", "Carte grise illisible"))
                .thenReturn(Mono.just(1));
        when(flotte.voirVehicule(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.rejeterVehicule(id, "admin-1", "Carte grise illisible"))
                .verifyComplete();

        verify(vehicules).rejeterVehicule(eq(id), eq("admin-1"), eq("Carte grise illisible"));
        verify(flotte).voirVehicule(id);
    }

    @Test
    @DisplayName("rejeter un véhicule absent (0 ligne) rend 404")
    void rejeterVehiculeAbsent() {
        UUID id = UUID.randomUUID();
        when(vehicules.rejeterVehicule(any(), any(), any())).thenReturn(Mono.just(0));

        StepVerifier.create(service.rejeterVehicule(id, "admin-1", "motif"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(flotte, never()).voirVehicule(any());
    }
}
