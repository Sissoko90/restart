package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.response.AffectationResponse;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.ReglementLigneResponse;
import com.restart.delivery_service.dto.response.StatistiquesLivraison;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.service.LivraisonService;
import com.restart.delivery_service.service.StatistiquesLivraisonService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * L'administration des livraisons (ADMIN / SUPER_ADMIN).
 *
 * <p>Le rôle est imposé en amont par {@code SecurityConfig} ({@code /admin/**}).
 * Les gestes ici sont ceux de Sankadi : préparer, dispatcher (manuel ou auto),
 * clôturer (poser le règlement), annuler, et lire l'état. Routé par
 * {@code gateway.produit.routes} ({@code /api/v1/admin/deliveries}).
 */
@RestController
@RequestMapping("/admin/deliveries")
public class AdminDeliveryController {

    private final LivraisonService livraisons;
    private final StatistiquesLivraisonService statistiques;

    public AdminDeliveryController(LivraisonService livraisons,
                                   StatistiquesLivraisonService statistiques) {
        this.livraisons = livraisons;
        this.statistiques = statistiques;
    }

    /** Liste filtrable par statut, paginée (plus récente d'abord). */
    @GetMapping
    public Flux<LivraisonResponse> lister(
            @RequestParam(required = false) StatutLivraison statut,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int taille) {
        return livraisons.lister(statut, page, taille);
    }

    /**
     * Le tableau de bord analytique : décomptes par statut, familles (abouties /
     * en vol / perdues), délai moyen, charge livreurs/partenaires, dette de
     * règlement par devise, et deux séries par jour (créées, livrées).
     *
     * <p>{@code jours} borne les séries et le délai moyen : 1..365, ramené dans
     * l'intervalle. {@code GET /admin/deliveries/stats?jours=30}
     */
    @GetMapping("/stats")
    public Mono<StatistiquesLivraison> stats(
            @RequestParam(name = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, Math.min(jours, 365));
        return statistiques.tableauDeBord(fenetre);
    }

    /** Détail d'une mission (sans restriction de portée : vue admin). */
    @GetMapping("/{id}")
    public Mono<LivraisonResponse> detail(@PathVariable UUID id) {
        return livraisons.voirAdmin(id);
    }

    /** Les offres d'affectation d'une mission. */
    @GetMapping("/{id}/affectations")
    public Flux<AffectationResponse> affectations(@PathVariable UUID id) {
        return livraisons.affectationsDe(id);
    }

    /** Les lignes de règlement d'une mission. */
    @GetMapping("/{id}/reglements")
    public Flux<ReglementLigneResponse> reglements(@PathVariable UUID id) {
        return livraisons.reglementsDe(id);
    }

    /** Marquer le colis prêt au retrait (dispatchable). */
    @PostMapping("/{id}/prete")
    public Mono<LivraisonResponse> marquerPrete(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(parQui -> livraisons.marquerPrete(id, parQui));
    }

    /**
     * Dispatch MANUEL : offrir à un livreur OU à un partenaire (exactement un).
     */
    @PostMapping("/{id}/dispatch")
    public Mono<AffectationResponse> dispatchManuel(
            @PathVariable UUID id,
            @RequestParam(required = false) UUID livreurId,
            @RequestParam(required = false) UUID partenaireId) {
        if ((livreurId == null) == (partenaireId == null)) {
            return Mono.error(new DeliveryException(HttpStatus.BAD_REQUEST,
                    "Fournir exactement un livreurId OU un partenaireId"));
        }
        return AppelantDelivery.identifiant().flatMap(parQui -> livreurId != null
                ? livraisons.dispatchManuelLivreur(id, livreurId, parQui)
                : livraisons.dispatchManuelPartenaire(id, partenaireId, parQui));
    }

    /** Dispatch AUTO : diffuser aux meilleurs candidats de la flotte interne. */
    @PostMapping("/{id}/dispatch-auto")
    public Mono<List<AffectationResponse>> dispatchAuto(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(parQui -> livraisons.dispatchAuto(id, parQui));
    }

    /** Clôturer une mission livrée : pose la ligne de règlement (à régler). */
    @PostMapping("/{id}/cloturer")
    public Mono<LivraisonResponse> cloturer(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(parQui -> livraisons.cloturer(id, parQui));
    }

    /** Annuler une mission (avant remise au livreur). */
    @PostMapping("/{id}/annuler")
    public Mono<LivraisonResponse> annuler(@PathVariable UUID id,
                                           @RequestParam(required = false) @Size(max = 300) String motif) {
        return AppelantDelivery.identifiant().flatMap(parQui -> livraisons.annuler(id, parQui, motif));
    }
}
