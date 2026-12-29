package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.AdhesionRequests.ConditionsPartenaire;
import com.restart.delivery_service.dto.request.AdhesionRequests.ConfigWebhook;
import com.restart.delivery_service.dto.request.AdhesionRequests.DecisionApprobation;
import com.restart.delivery_service.dto.request.AdhesionRequests.DecisionRefus;
import com.restart.delivery_service.dto.request.AdhesionRequests.EmissionCleApi;
import com.restart.delivery_service.dto.request.PenaliteRequests.EmettrePenalite;
import com.restart.delivery_service.dto.response.PenaliteResponse;
import com.restart.delivery_service.dto.response.PartenaireResponses.CleApiEmise;
import com.restart.delivery_service.dto.response.PartenaireResponses.CleApiResume;
import com.restart.delivery_service.dto.response.PartenaireResponses.PartenaireDetail;
import com.restart.delivery_service.dto.response.PartenaireResponses.WebhookConfigEmis;
import com.restart.delivery_service.dto.response.PartenaireResponses.WebhookConfigResume;
import com.restart.delivery_service.service.AdhesionPartenaireService;
import com.restart.delivery_service.service.PartenaireApiAdminService;
import com.restart.delivery_service.service.PenaliteService;
import com.restart.delivery_service.service.WebhookPartenaireService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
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
    private final PartenaireApiAdminService clesApi;
    private final WebhookPartenaireService webhooks;
    private final PenaliteService penalites;

    public AdminPartenaireController(AdhesionPartenaireService adhesions,
                                     PartenaireApiAdminService clesApi,
                                     WebhookPartenaireService webhooks,
                                     PenaliteService penalites) {
        this.adhesions = adhesions;
        this.clesApi = clesApi;
        this.webhooks = webhooks;
        this.penalites = penalites;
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

    // --- Pénalités du partenaire ---

    /**
     * Émettre une pénalité contre un partenaire (manquement aux conditions de
     * service). 400 motif inconnu, 404 partenaire introuvable, 409 non approuvé /
     * effacé. L'identité de l'admin décideur vient du jeton.
     */
    @PostMapping("/{id}/penalites")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<PenaliteResponse> emettrePenalite(@PathVariable UUID id,
                                                  @Valid @RequestBody EmettrePenalite req) {
        return AppelantDelivery.identifiant().flatMap(admin -> penalites.emettre(id, req, admin));
    }

    /** Les pénalités d'un partenaire, plus récentes d'abord, paginées. */
    @GetMapping("/{id}/penalites")
    public Flux<PenaliteResponse> listerPenalites(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return penalites.lister(id, page, taille);
    }

    /** Annuler une pénalité émise par erreur. 409 si déjà annulée, 404 si inconnue. */
    @PostMapping("/penalites/{penaliteId}/annuler")
    public Mono<PenaliteResponse> annulerPenalite(@PathVariable UUID penaliteId) {
        // L'annulateur est tracé (non-répudiation d'un acte financier), comme
        // l'émetteur à l'émission — identité tirée du jeton, jamais d'un paramètre.
        return AppelantDelivery.identifiant().flatMap(admin -> penalites.annuler(penaliteId, admin));
    }

    // --- Clés d'API du partenaire (intégration machine-à-machine, /partner/**) ---

    /**
     * Émettre une clé d'API pour le système du partenaire. Le secret n'est rendu
     * QU'ICI, une seule fois : delivery n'en garde que le hash. 404 si le
     * partenaire n'est pas recevable (non approuvé, inactif, anonymisé).
     */
    @PostMapping("/{id}/cles")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<CleApiEmise> emettreCle(@PathVariable UUID id,
                                        @Valid @RequestBody EmissionCleApi req) {
        return clesApi.emettre(id, req.libelle());
    }

    /** Lister les clés d'API d'un partenaire (identité et état, jamais le secret). */
    @GetMapping("/{id}/cles")
    public Flux<CleApiResume> listerCles(@PathVariable UUID id) {
        return clesApi.lister(id);
    }

    /** Révoquer une clé d'API compromise. 204 si révoquée ; 404 si inconnue ou déjà révoquée. */
    @DeleteMapping("/{id}/cles/{cleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> revoquerCle(@PathVariable UUID id, @PathVariable UUID cleId) {
        return clesApi.revoquer(id, cleId);
    }

    // --- Webhooks sortants du partenaire ---

    /**
     * Définir (ou mettre à jour) l'URL de rappel du partenaire. L'URL est validée
     * anti-SSRF (https + cible publique) ; 400 sinon. Rend le secret de signature
     * à transmettre au partenaire (il sert à vérifier les webhooks reçus).
     */
    @PutMapping("/{id}/webhook")
    public Mono<WebhookConfigEmis> definirWebhook(@PathVariable UUID id,
                                                  @Valid @RequestBody ConfigWebhook req) {
        return webhooks.definir(id, req.url());
    }

    /** Renouveler le secret de signature des webhooks. 404 si aucune config. */
    @PostMapping("/{id}/webhook/roter")
    public Mono<WebhookConfigEmis> roterWebhook(@PathVariable UUID id) {
        return webhooks.roter(id);
    }

    /** Lire la config de rappel (URL + état), SANS le secret. 404 si aucune. */
    @GetMapping("/{id}/webhook")
    public Mono<WebhookConfigResume> voirWebhook(@PathVariable UUID id) {
        return webhooks.voir(id);
    }

    /** Désactiver les rappels du partenaire. 204 ; 404 si aucune config. */
    @DeleteMapping("/{id}/webhook")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> desactiverWebhook(@PathVariable UUID id) {
        return webhooks.desactiver(id);
    }
}
