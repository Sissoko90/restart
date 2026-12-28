package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.EvaluationRequest;
import com.restart.delivery_service.dto.request.PositionRequest;
import com.restart.delivery_service.dto.request.RemiseRequest;
import com.restart.delivery_service.dto.response.AffectationResponse;
import com.restart.delivery_service.dto.response.EtaResponse;
import com.restart.delivery_service.dto.response.EvaluationResponses.EvaluationResponse;
import com.restart.delivery_service.dto.response.ItineraireResponse;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.LivreurResponse;
import com.restart.delivery_service.dto.response.OffreLivreurResponse;
import com.restart.delivery_service.dto.response.PointTrace;
import com.restart.delivery_service.dto.response.PositionResponse;
import com.restart.delivery_service.dto.response.SuiviResponse;
import com.restart.delivery_service.service.EvaluationService;
import com.restart.delivery_service.service.LivraisonService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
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
    private final EvaluationService evaluations;

    public DeliveryController(LivraisonService livraisons, EvaluationService evaluations) {
        this.livraisons = livraisons;
        this.evaluations = evaluations;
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

    // --- Livreur : son portail (découvrir offres et missions) ---

    /**
     * Mon profil de livreur.
     *
     * <p>Appelant pas (encore) livreur → <b>204 No Content</b> (et non 404) :
     * c'est une sonde de chargement du frontend, et ne pas être livreur est un
     * état normal, pas une erreur à faire aboyer la console du navigateur.
     */
    @GetMapping("/livreurs/moi")
    public Mono<ResponseEntity<LivreurResponse>> monProfilLivreur() {
        return AppelantDelivery.identifiant()
                .flatMap(livraisons::monProfilLivreur)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.noContent().build());
    }

    /** Mes offres d'affectation encore ouvertes, chacune avec sa mission. */
    @GetMapping("/livreurs/moi/offres")
    public Flux<OffreLivreurResponse> mesOffres() {
        return AppelantDelivery.identifiant().flatMapMany(livraisons::mesOffres);
    }

    /** Mes missions en cours (affectée, collectée, en livraison). */
    @GetMapping("/livreurs/moi/missions")
    public Flux<LivraisonResponse> mesMissions() {
        return AppelantDelivery.identifiant().flatMapMany(livraisons::mesMissions);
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

    // --- Suivi temps réel (P3) ---

    /**
     * Le livreur signale SA position courante, hors de toute mission, pour nourrir
     * le classement du dispatch par proximité. 204 : prise en compte. 404 si
     * l'appelant n'est pas un livreur connu. Distinct de {@code /{id}/position},
     * qui est la position liée à UNE course (vue par l'acheteur) ; celle-ci est
     * celle du livreur lui-même, qu'il soit en course ou disponible.
     */
    @PostMapping("/livreurs/moi/position")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> positionLivreur(@Valid @RequestBody PositionRequest req) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.enregistrerPositionLivreur(sub, req));
    }

    /**
     * Le livreur transmet sa position courante pendant la course. 204 : la
     * position est prise en compte (ou ignorée en silence par l'anti-flood).
     * 409 si la mission n'est pas en cours (rien à suivre).
     */
    @PostMapping("/{id}/position")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> position(@PathVariable UUID id, @Valid @RequestBody PositionRequest req) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.enregistrerPosition(id, sub, req));
    }

    /**
     * La dernière position connue de MA mission (acheteur) ou de MA course
     * (livreur). Rendu vide tant qu'aucun relevé n'est arrivé.
     */
    @GetMapping("/{id}/position")
    public Mono<PositionResponse> positionCourante(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.positionCourante(id, sub));
    }

    /**
     * L'estimation d'arrivée de MA mission (acheteur) ou de MA course (livreur),
     * calculée depuis la dernière position connue. Rendu vide tant qu'un ETA ne
     * peut pas être établi (pas de position, hors course, geo injoignable).
     */
    @GetMapping("/{id}/eta")
    public Mono<EtaResponse> eta(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.etaCourante(id, sub));
    }

    /**
     * Le suivi complet en un appel — statut, position, ETA — pour l'écran de
     * l'acheteur (ou du livreur) qui rafraîchit en boucle. Le statut est toujours
     * présent ; position et ETA sont nuls hors de la fenêtre de suivi.
     */
    @GetMapping("/{id}/suivi")
    public Mono<SuiviResponse> suivi(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.suivi(id, sub));
    }

    /**
     * L'itinéraire routier à tracer sur la carte : de la position courante du
     * livreur vers la destination. Rendu vide hors course, sans position, sans
     * destination, ou si geo est injoignable. Appel séparé du suivi : le routage
     * étant coûteux, l'écran le rafraîchit plus lentement que la position.
     */
    @GetMapping("/{id}/itineraire")
    public Mono<ItineraireResponse> itineraire(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.itineraireCourant(id, sub));
    }

    /**
     * Le REJEU du trajet réellement parcouru, depuis la piste DURABLE (base) :
     * tous les points, du départ à la remise. Distinct de {@code /suivi}, qui ne
     * donne la piste qu'en direct (Redis, éphémère) pendant la course ; celui-ci
     * survit à la fin de la mission — pour revoir un trajet, instruire un litige,
     * prouver un passage. 404 hors périmètre (acheteur destinataire ou livreur
     * affecté) ; liste vide tant qu'aucun point n'a été archivé.
     */
    @GetMapping("/{id}/trace")
    public Mono<List<PointTrace>> trace(@PathVariable UUID id) {
        return AppelantDelivery.identifiant().flatMap(sub -> livraisons.rejeuTrace(id, sub));
    }

    // --- Acheteur : noter le livreur de MA course terminée ---

    /**
     * Je note le livreur de MA course livrée : quatre critères (propreté,
     * satisfaction, délai, habillement) de 1 à 5, et un commentaire facultatif.
     * 400 si la course n'est pas terminée, 404 hors périmètre, 409 si déjà notée.
     */
    @PostMapping("/{id}/evaluation")
    public Mono<EvaluationResponse> evaluer(@PathVariable UUID id,
                                            @Valid @RequestBody EvaluationRequest demande) {
        return AppelantDelivery.identifiant().flatMap(sub -> evaluations.evaluer(id, sub, demande));
    }

    /**
     * L'évaluation que j'ai déjà posée sur MA course, s'il y en a une. Rendu vide
     * (200 sans corps) tant que je n'ai pas noté — l'écran de suivi s'en sert pour
     * décider d'afficher le formulaire de notation ou le récapitulatif.
     */
    @GetMapping("/{id}/evaluation")
    public Mono<ResponseEntity<EvaluationResponse>> monEvaluation(@PathVariable UUID id) {
        return AppelantDelivery.identifiant()
                .flatMap(sub -> evaluations.monEvaluation(id, sub))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.noContent().build());
    }
}
