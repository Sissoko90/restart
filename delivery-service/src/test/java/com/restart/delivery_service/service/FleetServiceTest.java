package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.FleetRequests.LivreurUpdate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeCreate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeUpdate;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.enums.StatutValidation;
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

        StepVerifier.create(service.creerLivreur(creation("u-moussa"), StatutValidation.VALIDE))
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

        StepVerifier.create(service.creerLivreur(creation("u-awa"), StatutValidation.VALIDE))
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

    @Test
    @DisplayName("créer une VOITURE rattachée à un livreur sans permis est refusé (409)")
    void voitureNeuveSansPermis() {
        UUID livreurId = UUID.randomUUID();
        Livreur sansPermis = new Livreur();
        sansPermis.setId(livreurId);
        sansPermis.setPermis(null); // aucun permis vérifié
        when(livreurs.findById(livreurId)).thenReturn(Mono.just(sansPermis));

        VehiculeCreate req = new VehiculeCreate("V-TEST", "VOITURE", "AB-123-CD", 500,
                null, null, null, null, null, livreurId, null, null, null, null);

        StepVerifier.create(service.creerVehicule(req, StatutValidation.VALIDE))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        // L'invariant coupe AVANT toute écriture : ni contrôle de numéro, ni save.
        verify(vehicules, never()).existsByNumero(any());
        verify(vehicules, never()).save(any());
    }

    @Test
    @DisplayName("passer un véhicule en VOITURE avec un conducteur sans permis est refusé (409)")
    void modifierEnVoitureSansPermis() {
        UUID vehiculeId = UUID.randomUUID();
        UUID livreurId = UUID.randomUUID();
        Livreur sansPermis = new Livreur();
        sansPermis.setId(livreurId);
        sansPermis.setPermis("   "); // permis blanc = pas de permis
        when(livreurs.findById(livreurId)).thenReturn(Mono.just(sansPermis));
        when(livreurs.comptageConducteursSansPermis(vehiculeId)).thenReturn(Mono.just(0L));

        VehiculeUpdate req = new VehiculeUpdate("V-TEST", "VOITURE", "AB-123-CD", 500,
                null, null, null, null, null, livreurId, null, null, null);

        StepVerifier.create(service.modifierVehicule(vehiculeId, req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(vehicules, never()).majExploitation(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("créer un véhicule d'un type hors liste fermée est refusé (400), rien n'est écrit")
    void creerTypeInconnuRefuse() {
        VehiculeCreate req = new VehiculeCreate("V-TEST", "TANK", null, null,
                null, null, null, null, null, null, null, null, null, null);

        StepVerifier.create(service.creerVehicule(req, StatutValidation.VALIDE))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        verify(vehicules, never()).existsByNumero(any());
        verify(vehicules, never()).save(any());
    }

    @Test
    @DisplayName("modifier un véhicule vers un type hors liste fermée est refusé (400)")
    void modifierTypeInconnuRefuse() {
        VehiculeUpdate req = new VehiculeUpdate("V-TEST", "trottinette", null, null,
                null, null, null, null, null, null, null, null, null);

        StepVerifier.create(service.modifierVehicule(UUID.randomUUID(), req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        verify(vehicules, never()).majExploitation(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("validerPermis fail-closed : un type stocké inconnu/NULL exige le permis (409)")
    void validerPermisTypeInconnuFailClosed() {
        UUID veh = UUID.randomUUID();
        com.restart.delivery_service.entities.Vehicule v =
                new com.restart.delivery_service.entities.Vehicule();
        v.setId(veh);
        v.setType(null); // donnée héritée neutralisée (type NULL)
        when(vehicules.findById(veh)).thenReturn(Mono.just(v));

        // Livreur SANS permis affecté à ce véhicule : un type inconnu pourrait être
        // une voiture → on refuse par défaut.
        StepVerifier.create(service.validerPermis(veh, null))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();
    }

    @Test
    @DisplayName("validerPermis : un type connu non-voiture (VELO) ne réclame pas de permis")
    void validerPermisVeloSansPermis() {
        UUID veh = UUID.randomUUID();
        com.restart.delivery_service.entities.Vehicule v =
                new com.restart.delivery_service.entities.Vehicule();
        v.setId(veh);
        v.setType("VELO");
        when(vehicules.findById(veh)).thenReturn(Mono.just(v));

        StepVerifier.create(service.validerPermis(veh, null)).verifyComplete();
    }
}
