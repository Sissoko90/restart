package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.RemiseRequest;
import com.restart.delivery_service.dto.response.AffectationResponse;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.service.LivraisonService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Le suivi et l'exécution d'une livraison, côté acheteur et côté livreur.
 *
 * <h2>Une seule surface, deux acteurs, une portée vérifiée par le service</h2>
 *
 * L'acheteur consulte SA mission ; le livreur exécute SA course (accepter,
 * collecter, partir, remettre). L'identité vient toujours du jeton
 * ({@link AppelantDelivery}), jamais d'un paramètre, et {@code LivraisonService}
 * refuse en 404 toute mission hors périmètre (règle IDOR). Aucune règle d'accès
 * n'est écrite ici : le contrôleur relie l'URL à l'identité, le service tranche.
 *
 * <p>Routé par {@code gateway.produit.routes} ({@code /api/v1/deliveries} →
 * {@code /deliveries}, préfixe retiré par la passerelle).
 */
@RestController
@RequestMapping("/deliveries")
public class DeliveryController {

    private final LivraisonService livraisons;

    public DeliveryController(LivraisonService livraisons) {
        this.livraisons = livraisons;
    }

    /** Ma mission (acheteur destinataire) ou ma course (livreur affecté). 404 sinon. */
    @GetMapping("/{id}")
    public Mono<LivraisonResponse> voir(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.voir(id, sub));
    }

    /** Le suivi de la livraison de MA commande. */
    @GetMapping("/commande/{commandeId}")
    public Mono<LivraisonResponse> parCommande(@PathVariable UUID commandeId) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.parCommande(commandeId, sub));
    }

    // --- Livreur : réponse aux offres ---

    /** J'accepte une offre d'affectation : la mission passe affectée. 409 si déjà prise. */
    @PostMapping("/affectations/{affectationId}/accepter")
    public Mono<LivraisonResponse> accepter(@PathVariable UUID affectationId) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.accepterOffre(affectationId, sub));
    }

    /** Je refuse une offre d'affectation. */
    @PostMapping("/affectations/{affectationId}/refuser")
    public Mono<AffectationResponse> refuser(@PathVariable UUID affectationId,
                                             @RequestParam(required = false) @Size(max = 300) String motif) {
        return AppelantDelivery.identifiant()
                .flatMap(sub -> livraisons.refuserOffre(affectationId, sub, motif));
    }

    // --- Livreur : exécution de la course ---

    /** J'ai collecté le colis chez la boutique. */
    @PostMapping("/{id}/collecte")
    public Mono<LivraisonResponse> collecter(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.collecter(id, sub));
    }

    /** Je pars en livraison : un code de remise part à l'acheteur. */
    @PostMapping("/{id}/en-livraison")
    public Mono<LivraisonResponse> demarrer(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.demarrer(id, sub));
    }

    /** Je fais renvoyer le code à l'acheteur (non reçu). */
    @PostMapping("/{id}/renvoyer-code")
    public Mono<LivraisonResponse> renvoyer(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.renvoyerCode(id, sub));
    }

    /** Je saisis le code dicté par l'acheteur : si correct, la mission est livrée. */
    @PostMapping("/{id}/remettre")
    public Mono<LivraisonResponse> remettre(@PathVariable UUID id,
                                            @Valid @RequestBody RemiseRequest demande) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.remettre(id, sub, demande.code()));
    }

    /** Je signale une tentative de remise échouée (absent, adresse introuvable…). */
    @PostMapping("/{id}/echec")
    public Mono<LivraisonResponse> echouer(@PathVariable UUID id,
                                           @RequestParam(required = false) @Size(max = 300) String motif) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.echouer(id, sub, motif));
    }
}
