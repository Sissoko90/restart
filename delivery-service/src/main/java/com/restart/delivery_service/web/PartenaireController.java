package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.AdhesionRequests.DemandeAdhesion;
import com.restart.delivery_service.dto.request.InvitationRequests.InviterLivreur;
import com.restart.delivery_service.dto.request.PartenaireFlotteRequests.MajLivreurDuPartenaire;
import com.restart.delivery_service.dto.request.PartenaireFlotteRequests.VehiculeDuPartenaire;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.dto.response.InvitationResponses.InvitationCreee;
import com.restart.delivery_service.dto.response.InvitationResponses.InvitationDetail;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.PartenaireResponses.MonAdhesion;
import com.restart.delivery_service.dto.response.PartenaireResponses.StatsPartenaire;
import com.restart.delivery_service.dto.response.PenaliteResponse;
import com.restart.delivery_service.dto.response.ReglementLigneResponse;
import com.restart.delivery_service.dto.response.SuiviActifResponse;
import com.restart.delivery_service.service.AdhesionPartenaireService;
import com.restart.delivery_service.service.InvitationLivreurService;
import com.restart.delivery_service.service.PartenaireDashboardService;
import com.restart.delivery_service.service.PartenaireFlotteService;
import com.restart.delivery_service.service.PenaliteService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * Le portail partenaire, côté demandeur : déposer une adhésion et suivre son état.
 *
 * <h2>Une seule surface, l'identité vient du jeton</h2>
 *
 * Le demandeur dépose SA demande et consulte SA propre adhésion. L'identité vient
 * toujours du {@link AppelantDelivery}, jamais d'un paramètre : nul ne candidate
 * ni ne consulte au nom d'un autre. La décision (approuver / refuser) n'est PAS
 * ici — elle est réservée à l'administrateur ({@code AdminPartenaireController}).
 *
 * <p>Routé par {@code gateway.produit.routes} ({@code /api/v1/deliveries} →
 * {@code /deliveries}). Le segment {@code partenaires} ne recoupe aucune route de
 * {@code DeliveryController}.
 */
@RestController
@RequestMapping("/deliveries/partenaires")
public class PartenaireController {

    private final AdhesionPartenaireService adhesions;
    private final PartenaireDashboardService dashboard;
    private final PartenaireFlotteService flotte;
    private final InvitationLivreurService invitations;
    private final PenaliteService penalites;

    public PartenaireController(AdhesionPartenaireService adhesions,
                                PartenaireDashboardService dashboard,
                                PartenaireFlotteService flotte,
                                InvitationLivreurService invitations,
                                PenaliteService penalites) {
        this.adhesions = adhesions;
        this.dashboard = dashboard;
        this.flotte = flotte;
        this.invitations = invitations;
        this.penalites = penalites;
    }

    /** Je dépose une demande d'adhésion partenaire. 409 si j'en ai déjà une. */
    @PostMapping("/adhesion")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<MonAdhesion> deposer(@Valid @RequestBody DemandeAdhesion req) {
        return AppelantDelivery.identifiant().flatMap(sub -> adhesions.deposerDemande(sub, req));
    }

    /**
     * Mon adhésion et son état (statut, conditions, motif d'un refus).
     *
     * <p>Pas de dossier → <b>204 No Content</b> (et non 404) : l'absence d'adhésion
     * est un état normal pour un compte qui n'a jamais candidaté, pas une erreur.
     * Le frontend sonde cet endroit au chargement ; un 404 y ferait aboyer la
     * console du navigateur sans que rien ne soit cassé.
     */
    @GetMapping("/moi")
    public Mono<ResponseEntity<MonAdhesion>> monAdhesion() {
        return AppelantDelivery.identifiant()
                .flatMap(adhesions::monAdhesion)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.noContent().build());
    }

    // --- Tableau de bord (porté par mon partenaire) ---

    /** Mes missions (celles confiées à mon partenaire), paginées. */
    @GetMapping("/moi/missions")
    public Flux<LivraisonResponse> mesMissions(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return AppelantDelivery.identifiant().flatMapMany(sub -> dashboard.mesMissions(sub, page, taille));
    }

    /** Mes lignes de règlement (ce qui m'est dû / réglé), paginées. */
    @GetMapping("/moi/reglements")
    public Flux<ReglementLigneResponse> mesReglements(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return AppelantDelivery.identifiant().flatMapMany(sub -> dashboard.mesReglements(sub, page, taille));
    }

    /** Mes livreurs (ceux rattachés à mon partenaire). */
    @GetMapping("/moi/livreurs")
    public Flux<LivreurDetail> mesLivreurs() {
        return AppelantDelivery.identifiant().flatMapMany(dashboard::mesLivreurs);
    }

    /** Mes indicateurs agrégés. */
    @GetMapping("/moi/stats")
    public Mono<StatsPartenaire> mesStats() {
        return AppelantDelivery.identifiant().flatMap(dashboard::mesStats);
    }

    /** Mes pénalités (celles infligées à mon partenaire), plus récentes d'abord. */
    @GetMapping("/moi/penalites")
    public Flux<PenaliteResponse> mesPenalites(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return AppelantDelivery.identifiant().flatMapMany(sub -> penalites.mesPenalites(sub, page, taille));
    }

    /**
     * La carte live de MES missions : celles en cours de livraison confiées à mon
     * partenaire, avec leur dernière position. {@code GET /deliveries/partenaires/moi/suivi/actifs}
     */
    @GetMapping("/moi/suivi/actifs")
    public Flux<SuiviActifResponse> mesSuivisActifs() {
        return AppelantDelivery.identifiant().flatMapMany(dashboard::mesSuivisActifs);
    }

    // --- Flotte en libre-service (mes livreurs / mes véhicules) ---
    //
    // Le périmètre (partenaireId, type PARTNER_MANAGED) est imposé par le service,
    // jamais pris du corps. La LISTE des livreurs est servie par le tableau de bord
    // (`/moi/livreurs` ci-dessus) ; ici, l'invitation et les gestes d'exploitation.
    //
    // On n'enregistre PAS un livreur par un authUserId du corps : un partenaire ne
    // peut pas lier le compte d'un tiers sans consentement. Il INVITE ; le livreur
    // naît à l'acceptation, par l'invité (voir InvitationController).

    /** J'invite un livreur. Le jeton à transmettre est rendu une seule fois. */
    @PostMapping("/moi/livreurs/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<InvitationCreee> inviterLivreur(@Valid @RequestBody InviterLivreur req) {
        return AppelantDelivery.identifiant().flatMap(sub -> invitations.inviter(sub, req));
    }

    /** Mes invitations et leur état (jamais le jeton ni son empreinte). */
    @GetMapping("/moi/livreurs/invitations")
    public Flux<InvitationDetail> mesInvitations() {
        return AppelantDelivery.identifiant().flatMapMany(invitations::mesInvitations);
    }

    /** Je révoque une de MES invitations encore ouvertes (404 sinon). */
    @PostMapping("/moi/livreurs/invitations/{id}/revoquer")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> revoquerInvitation(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> invitations.revoquer(sub, id));
    }

    /** Je modifie un de MES livreurs (404 si ce n'est pas le mien). */
    @PutMapping("/moi/livreurs/{id}")
    public Mono<LivreurDetail> modifierLivreur(@PathVariable UUID id,
                                               @Valid @RequestBody MajLivreurDuPartenaire req) {
        return AppelantDelivery.identifiant().flatMap(sub -> flotte.modifierLivreur(sub, id, req));
    }

    /** J'active un de MES livreurs (il redevient candidat au dispatch). */
    @PostMapping("/moi/livreurs/{id}/actif")
    public Mono<LivreurDetail> activerLivreur(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> flotte.definirActifLivreur(sub, id, true));
    }

    /** Je désactive un de MES livreurs (il sort du dispatch). */
    @PostMapping("/moi/livreurs/{id}/inactif")
    public Mono<LivreurDetail> desactiverLivreur(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> flotte.definirActifLivreur(sub, id, false));
    }

    /** Mes véhicules. */
    @GetMapping("/moi/vehicules")
    public Flux<Vehicule> mesVehicules() {
        return AppelantDelivery.identifiant().flatMapMany(flotte::mesVehicules);
    }

    /** J'enregistre un véhicule de MA flotte. */
    @PostMapping("/moi/vehicules")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<Vehicule> ajouterVehicule(@Valid @RequestBody VehiculeDuPartenaire req) {
        return AppelantDelivery.identifiant().flatMap(sub -> flotte.ajouterVehicule(sub, req));
    }

    /** Je modifie un de MES véhicules (404 si ce n'est pas le mien). */
    @PutMapping("/moi/vehicules/{id}")
    public Mono<Vehicule> modifierVehicule(@PathVariable UUID id,
                                           @Valid @RequestBody VehiculeDuPartenaire req) {
        return AppelantDelivery.identifiant().flatMap(sub -> flotte.modifierVehicule(sub, id, req));
    }

    /** J'active un de MES véhicules. */
    @PostMapping("/moi/vehicules/{id}/actif")
    public Mono<Vehicule> activerVehicule(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> flotte.definirActifVehicule(sub, id, true));
    }

    /** Je désactive un de MES véhicules. */
    @PostMapping("/moi/vehicules/{id}/inactif")
    public Mono<Vehicule> desactiverVehicule(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> flotte.definirActifVehicule(sub, id, false));
    }
}
