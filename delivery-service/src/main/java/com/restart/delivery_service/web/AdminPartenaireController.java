package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.AdhesionRequests.ConditionsPartenaire;
import com.restart.delivery_service.dto.request.AdhesionRequests.DecisionApprobation;
import com.restart.delivery_service.dto.request.AdhesionRequests.DecisionRefus;
import com.restart.delivery_service.dto.response.PartenaireResponses.PartenaireDetail;
import com.restart.delivery_service.service.AdhesionPartenaireService;
import com.restart.delivery_service.util.AppelantDelivery;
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
 * L'administration des adhésions partenaires (ADMIN / SUPER_ADMIN).
 *
 * <p>Le rôle est imposé en amont par {@code SecurityConfig} ({@code /admin/**}).
 * L'admin consulte la file des demandes, approuve (avec conditions) ou refuse
 * (avec motif), met en pause / réactive un partenaire, et édite ses conditions.
 * L'identité de l'admin décideur vient du jeton ({@link AppelantDelivery}), jamais
 * d'un paramètre. Routé par {@code gateway.produit.routes}
 * ({@code /api/v1/admin/deliveries}) ; monté sous {@code /partenaires} pour
 * réutiliser cette route sans recouper {@code AdminDeliveryController}.
 */
@RestController
@RequestMapping("/admin/deliveries/partenaires")
public class AdminPartenaireController {

    private final AdhesionPartenaireService adhesions;

    public AdminPartenaireController(AdhesionPartenaireService adhesions) {
        this.adhesions = adhesions;
    }

    /** La file des adhésions, filtrable par statut (ex. EN_ATTENTE), paginée. */
    @GetMapping
    public Flux<PartenaireDetail> lister(
            @RequestParam(required = false) String statut,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return adhesions.lister(statut, page, taille);
    }

    @GetMapping("/{id}")
    public Mono<PartenaireDetail> detail(@PathVariable UUID id) {
        return adhesions.voir(id);
    }

    /** Approuver une demande en attente, en posant ses conditions commerciales. */
    @PostMapping("/{id}/approuver")
    public Mono<PartenaireDetail> approuver(@PathVariable UUID id,
                                            @Valid @RequestBody DecisionApprobation req) {
        return AppelantDelivery.identifiant().flatMap(admin -> adhesions.approuver(id, req, admin));
    }

    /** Refuser une demande en attente, avec un motif rendu au demandeur. */
    @PostMapping("/{id}/refuser")
    public Mono<PartenaireDetail> refuser(@PathVariable UUID id,
                                          @Valid @RequestBody DecisionRefus req) {
        return AppelantDelivery.identifiant().flatMap(admin -> adhesions.refuser(id, req, admin));
    }

    /** Mettre en pause un partenaire approuvé (il sort du dispatch). */
    @PostMapping("/{id}/suspendre")
    public Mono<PartenaireDetail> suspendre(@PathVariable UUID id) {
        return adhesions.definirActif(id, false);
    }

    /** Réactiver un partenaire approuvé mis en pause. */
    @PostMapping("/{id}/reactiver")
    public Mono<PartenaireDetail> reactiver(@PathVariable UUID id) {
        return adhesions.definirActif(id, true);
    }

    /** Éditer les conditions d'un partenaire (nom, contact, zones, rémunération). */
    @PutMapping("/{id}/conditions")
    public Mono<PartenaireDetail> modifierConditions(@PathVariable UUID id,
                                                     @Valid @RequestBody ConditionsPartenaire req) {
        return adhesions.modifierConditions(id, req);
    }
}
