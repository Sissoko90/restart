package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.FleetRequests.LivreurUpdate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeCreate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeUpdate;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.service.FleetService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La gestion de FLOTTE (ADMIN / SUPER_ADMIN) : livreurs et véhicules de SanKadi.
 *
 * <p>Monté sous {@code /admin/deliveries/fleet} — sous le préfixe déjà routé vers
 * delivery-service ({@code /api/v1/admin/deliveries}), pour ne pas ajouter de
 * route passerelle. Le rôle est imposé en amont par {@code SecurityConfig}
 * ({@code /admin/**}). Les chemins ont au moins deux segments après
 * {@code /deliveries}, donc aucune collision avec les gestes à un segment de
 * {@link AdminDeliveryController} ({@code /deliveries/{id}}).
 *
 * <h2>Désactiver, pas supprimer</h2>
 *
 * Pas de {@code DELETE} : un livreur ou un véhicule est référencé par des missions
 * et des règlements. On RETIRE de la flotte par {@code /inactif} (et on réintègre
 * par {@code /actif}) ; {@link FleetService} explique pourquoi.
 */
@RestController
@RequestMapping("/admin/deliveries/fleet")
public class AdminFleetController {

    private final FleetService fleet;

    public AdminFleetController(FleetService fleet) {
        this.fleet = fleet;
    }

    // ------------------------------------------------------------------
    // Livreurs
    // ------------------------------------------------------------------

    @GetMapping("/livreurs")
    public Flux<LivreurDetail> listerLivreurs(
            @RequestParam(required = false) Boolean actif,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return fleet.listerLivreurs(actif, page, taille);
    }

    @PostMapping("/livreurs")
    public Mono<LivreurDetail> creerLivreur(@Valid @RequestBody LivreurCreate req) {
        return fleet.creerLivreur(req);
    }

    @GetMapping("/livreurs/{id}")
    public Mono<LivreurDetail> voirLivreur(@PathVariable UUID id) {
        return fleet.voirLivreur(id);
    }

    @PutMapping("/livreurs/{id}")
    public Mono<LivreurDetail> modifierLivreur(@PathVariable UUID id,
                                               @Valid @RequestBody LivreurUpdate req) {
        return fleet.modifierLivreur(id, req);
    }

    @PostMapping("/livreurs/{id}/actif")
    public Mono<LivreurDetail> activerLivreur(@PathVariable UUID id) {
        return fleet.definirActifLivreur(id, true);
    }

    @PostMapping("/livreurs/{id}/inactif")
    public Mono<LivreurDetail> desactiverLivreur(@PathVariable UUID id) {
        return fleet.definirActifLivreur(id, false);
    }

    // ------------------------------------------------------------------
    // Véhicules
    // ------------------------------------------------------------------

    @GetMapping("/vehicules")
    public Flux<Vehicule> listerVehicules(
            @RequestParam(required = false) UUID livreurId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return fleet.listerVehicules(livreurId, page, taille);
    }

    @PostMapping("/vehicules")
    public Mono<Vehicule> creerVehicule(@Valid @RequestBody VehiculeCreate req) {
        return fleet.creerVehicule(req);
    }

    @GetMapping("/vehicules/{id}")
    public Mono<Vehicule> voirVehicule(@PathVariable UUID id) {
        return fleet.voirVehicule(id);
    }

    @PutMapping("/vehicules/{id}")
    public Mono<Vehicule> modifierVehicule(@PathVariable UUID id,
                                           @Valid @RequestBody VehiculeUpdate req) {
        return fleet.modifierVehicule(id, req);
    }

    @PostMapping("/vehicules/{id}/actif")
    public Mono<Vehicule> activerVehicule(@PathVariable UUID id) {
        return fleet.definirActifVehicule(id, true);
    }

    @PostMapping("/vehicules/{id}/inactif")
    public Mono<Vehicule> desactiverVehicule(@PathVariable UUID id) {
        return fleet.definirActifVehicule(id, false);
    }
}
