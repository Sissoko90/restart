package com.restart.order_service.web;

import com.restart.order_service.constants.CheminsDesCommandes;
import com.restart.order_service.dto.request.DemandeBoutiquePromoRequest;
import com.restart.order_service.dto.response.PromoCodeResponse;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.security.ResolveurDePortee;
import com.restart.order_service.service.ServiceDePromo;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * Les demandes de code promo d'une boutique, dans son espace vendeur.
 *
 * <h2>La boutique vient du jeton, jamais du chemin</h2>
 *
 * Tout est relatif a {@code /boutique/promotions} : la boutique est celle du
 * porteur, lue par {@link ResolveurDePortee}. Un compte sans boutique recoit
 * 404 (et non une liste vide, qui laisserait croire a une boutique sans
 * demande). Un chemin portant un identifiant de boutique laisserait proposer un
 * code au nom d'une autre.
 */
@RestController
@RequestMapping(CheminsDesCommandes.BOUTIQUE_PROMOS)
public class VendeurPromoController {

    private final ServiceDePromo promos;
    private final ResolveurDePortee portees;

    public VendeurPromoController(ServiceDePromo promos, ResolveurDePortee portees) {
        this.promos = promos;
        this.portees = portees;
    }

    /** Mes demandes de code (en attente, approuvees, refusees). */
    @GetMapping
    public Mono<List<PromoCodeResponse>> mesDemandes() {
        return portees.courante()
                .flatMap(portee -> portee.boutiqueId() == null
                        ? Mono.error(OrderException.introuvable())
                        : promos.mesDemandes(portee.boutiqueId()).collectList());
    }

    /** Propose un code pour ma boutique. Nait en attente de l'administration. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<PromoCodeResponse> proposer(@Valid @RequestBody DemandeBoutiquePromoRequest demande) {
        return portees.courante()
                .flatMap(portee -> portee.boutiqueId() == null
                        ? Mono.error(OrderException.introuvable())
                        : promos.proposerParBoutique(demande, portee.boutiqueId(),
                                portee.authUserId()));
    }

    /** Annule une de mes demandes, tant qu'elle est en attente. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> annuler(@PathVariable UUID id) {
        return portees.courante()
                .flatMap(portee -> portee.boutiqueId() == null
                        ? Mono.error(OrderException.introuvable())
                        : promos.annulerDemande(id, portee.boutiqueId()));
    }
}
