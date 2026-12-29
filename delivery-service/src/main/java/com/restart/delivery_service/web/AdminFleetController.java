package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.FleetRequests.LivreurUpdate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeCreate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeUpdate;
import com.restart.delivery_service.dto.response.EvaluationResponses.ResumeEvaluations;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.dto.request.ValidationFlotteRequests.Rejet;
import com.restart.delivery_service.dto.request.ValidationFlotteRequests.Validation;
import com.restart.delivery_service.enums.StatutValidation;
import com.restart.delivery_service.service.EvaluationService;
import com.restart.delivery_service.service.FleetService;
import com.restart.delivery_service.service.ValidationFlotteService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * <h2>Désactiver, pas supprimer — sauf véhicule jamais utilisé</h2>
 *
 * Un livreur ou un véhicule RATTACHÉ à des missions et des règlements ne se
 * supprime pas : on le RETIRE de la flotte par {@code /inactif} (réintégration par
 * {@code /actif}), ou on le met en {@code /panne} ; {@link FleetService} explique
 * pourquoi. Seule exception : un véhicule créé par erreur et JAMAIS référencé peut
 * être supprimé ({@code DELETE /vehicules/{id}}) — le service refuse (409) dès qu'un
 * lien existe, de sorte qu'aucune référence ni aucun historique ne disparaît.
 */
@RestController
@RequestMapping("/admin/deliveries/fleet")
public class AdminFleetController {

    private final FleetService fleet;
    private final EvaluationService evaluations;
    private final ValidationFlotteService validation;

    public AdminFleetController(FleetService fleet, EvaluationService evaluations,
                                ValidationFlotteService validation) {
        this.fleet = fleet;
        this.evaluations = evaluations;
        this.validation = validation;
    }

    // ------------------------------------------------------------------
    // Livreurs
    // ------------------------------------------------------------------

    @GetMapping("/livreurs")
    public Flux<LivreurDetail> listerLivreurs(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean actif,
            @RequestParam(required = false) Boolean banni,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return fleet.listerLivreurs(q, actif, banni, page, taille);
    }

    @PostMapping("/livreurs")
    public Mono<LivreurDetail> creerLivreur(@Valid @RequestBody LivreurCreate req) {
        return fleet.creerLivreur(req, StatutValidation.VALIDE);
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

    /**
     * BANNIT un livreur : plus fort qu'une désactivation. Il sort du dispatch et
     * reste marqué banni ; seule une réactivation admin ({@code /actif}) lève le ban.
     */
    @PostMapping("/livreurs/{id}/bannir")
    public Mono<LivreurDetail> bannirLivreur(@PathVariable UUID id) {
        return fleet.bannirLivreur(id);
    }

    /**
     * Supprime un livreur JAMAIS UTILISÉ (créé par erreur). Refuse (409) s'il est
     * rattaché à une mission : on désactive ou on bannit plutôt que de casser des
     * références comptables.
     */
    @DeleteMapping("/livreurs/{id}")
    public Mono<Void> supprimerLivreur(@PathVariable UUID id) {
        return fleet.supprimerLivreur(id);
    }

    /**
     * Le BILAN de satisfaction d'un livreur, noté par les clients après livraison :
     * moyennes par critère (propreté, satisfaction, délai, habillement) et globale,
     * nombre d'avis, et les commentaires récents — anonymisés (on lit le livreur,
     * pas qui l'a noté). Résumé « vide » (zéro avis, moyennes nulles) si jamais noté.
     */
    @GetMapping("/livreurs/{id}/evaluations")
    public Mono<ResumeEvaluations> evaluationsLivreur(@PathVariable UUID id) {
        return evaluations.resume(id);
    }

    // ------------------------------------------------------------------
    // Véhicules
    // ------------------------------------------------------------------

    @GetMapping("/vehicules")
    public Flux<Vehicule> listerVehicules(
            @RequestParam(required = false) UUID livreurId,
            @RequestParam(required = false) String etat,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return fleet.listerVehicules(livreurId, etat, q, page, taille);
    }

    @PostMapping("/vehicules")
    public Mono<Vehicule> creerVehicule(@Valid @RequestBody VehiculeCreate req) {
        return fleet.creerVehicule(req, StatutValidation.VALIDE);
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

    /** Signale une PANNE : le véhicule sort du dispatch jusqu'à réactivation. */
    @PostMapping("/vehicules/{id}/panne")
    public Mono<Vehicule> signalerPanneVehicule(@PathVariable UUID id) {
        return fleet.signalerPanneVehicule(id);
    }

    /**
     * Supprime un véhicule JAMAIS UTILISÉ (créé par erreur). Refuse (409) s'il est
     * rattaché à une mission ou à un livreur : on désactive ou on met en panne
     * plutôt que de casser des références. Son numéro de flotte redevient libre.
     */
    @DeleteMapping("/vehicules/{id}")
    public Mono<Void> supprimerVehicule(@PathVariable UUID id) {
        return fleet.supprimerVehicule(id);
    }

    // ------------------------------------------------------------------
    // Validation administrative de la flotte partenaire (pièces à contrôler)
    // ------------------------------------------------------------------

    /** Les livreurs enregistrés par un partenaire, en attente de contrôle des pièces. */
    @GetMapping("/validation/livreurs")
    public Flux<LivreurDetail> livreursEnAttente() {
        return validation.livreursEnAttente();
    }

    /** Valide un livreur : il devient dispatchable (si par ailleurs actif). Lié à la révision vue. */
    @PostMapping("/livreurs/{id}/valider")
    public Mono<LivreurDetail> validerLivreur(@PathVariable UUID id, @Valid @RequestBody Validation req) {
        return AppelantDelivery.identifiant()
                .flatMap(admin -> validation.validerLivreur(id, admin, req.revisionVue()));
    }

    /** Rejette un livreur avec un motif rendu au partenaire (qui corrige et resoumet). Lié à la révision vue. */
    @PostMapping("/livreurs/{id}/rejeter")
    public Mono<LivreurDetail> rejeterLivreur(@PathVariable UUID id, @Valid @RequestBody Rejet req) {
        return AppelantDelivery.identifiant()
                .flatMap(admin -> validation.rejeterLivreur(id, admin, req.motif(), req.revisionVue()));
    }

    /** Les véhicules enregistrés par un partenaire, en attente de contrôle des pièces. */
    @GetMapping("/validation/vehicules")
    public Flux<Vehicule> vehiculesEnAttente() {
        return validation.vehiculesEnAttente();
    }

    /** Valide un véhicule : il devient dispatchable (si par ailleurs actif). Lié à la révision vue. */
    @PostMapping("/vehicules/{id}/valider")
    public Mono<Vehicule> validerVehicule(@PathVariable UUID id, @Valid @RequestBody Validation req) {
        return AppelantDelivery.identifiant()
                .flatMap(admin -> validation.validerVehicule(id, admin, req.revisionVue()));
    }

    /** Rejette un véhicule avec un motif rendu au partenaire. Lié à la révision vue. */
    @PostMapping("/vehicules/{id}/rejeter")
    public Mono<Vehicule> rejeterVehicule(@PathVariable UUID id, @Valid @RequestBody Rejet req) {
        return AppelantDelivery.identifiant()
                .flatMap(admin -> validation.rejeterVehicule(id, admin, req.motif(), req.revisionVue()));
    }
}
