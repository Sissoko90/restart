package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.AdhesionRequests.DemandeAdhesion;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.PartenaireResponses.MonAdhesion;
import com.restart.delivery_service.dto.response.PartenaireResponses.StatsPartenaire;
import com.restart.delivery_service.dto.response.ReglementLigneResponse;
import com.restart.delivery_service.service.AdhesionPartenaireService;
import com.restart.delivery_service.service.PartenaireDashboardService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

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

    public PartenaireController(AdhesionPartenaireService adhesions,
                                PartenaireDashboardService dashboard) {
        this.adhesions = adhesions;
        this.dashboard = dashboard;
    }

    /** Je dépose une demande d'adhésion partenaire. 409 si j'en ai déjà une. */
    @PostMapping("/adhesion")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<MonAdhesion> deposer(@Valid @RequestBody DemandeAdhesion req) {
        return AppelantDelivery.identifiant().flatMap(sub -> adhesions.deposerDemande(sub, req));
    }

    /** Mon adhésion et son état (statut, conditions, motif d'un refus). 404 sinon. */
    @GetMapping("/moi")
    public Mono<MonAdhesion> monAdhesion() {
        return AppelantDelivery.identifiant().flatMap(adhesions::monAdhesion);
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
}
