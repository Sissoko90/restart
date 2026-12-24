package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.RemiseRequest;
import com.restart.delivery_service.dto.request.PositionRequest;
import com.restart.delivery_service.dto.response.AffectationResponse;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.OffreLivreurResponse;
import com.restart.delivery_service.service.PartnerApiActionService;
import com.restart.delivery_service.service.PartnerApiLectureService;
import com.restart.delivery_service.util.AppelantPartenaire;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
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

import java.util.UUID;

/**
 * L'API machine-à-machine du PARTENAIRE ({@code /partner/**}) : son propre
 * système lit ses offres et ses missions sans personne connectée.
 *
 * <h2>Pas de JWT, une identité par clé + secret</h2>
 *
 * L'appelant s'authentifie par {@code X-Partner-Key} + {@code X-Partner-Secret}
 * ({@code PartnerApiAuthWebFilter}) ; son identité (le {@code partenaireId}) est
 * lue par {@link AppelantPartenaire}, jamais depuis un paramètre. La portée est
 * scellée dessus par le service, qui rend 404 hors périmètre (IDOR). Aucune
 * règle d'accès n'est écrite ici.
 *
 * <p>Routé par {@code gateway.produit.routes} ({@code /api/v1/partner} →
 * {@code /partner}, préfixe retiré par la passerelle ; chemin public au JWT de la
 * passerelle, mais signé HMAC et authentifié par clé en aval).
 */
@RestController
@RequestMapping("/partner")
public class PartnerController {

    private final PartnerApiLectureService lecture;
    private final PartnerApiActionService actions;

    public PartnerController(PartnerApiLectureService lecture, PartnerApiActionService actions) {
        this.lecture = lecture;
        this.actions = actions;
    }

    /** Mes offres d'affectation encore ouvertes, chacune avec l'aperçu (sans PII) de sa mission. */
    @GetMapping("/offres")
    public Flux<OffreLivreurResponse> offres() {
        return AppelantPartenaire.identifiant().flatMapMany(lecture::offres);
    }

    /** Mes missions confiées, plus récentes d'abord, paginées. */
    @GetMapping("/missions")
    public Flux<LivraisonResponse> missions(@RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "50") int taille) {
        return AppelantPartenaire.identifiant().flatMapMany(id -> lecture.missions(id, page, taille));
    }

    /** Le détail d'UNE de mes missions (avec coordonnées de remise). 404 hors périmètre. */
    @GetMapping("/missions/{id}")
    public Mono<LivraisonResponse> mission(@PathVariable UUID id) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> lecture.mission(partenaireId, id));
    }

    // --- Réponse aux offres ---

    /** J'accepte une offre qui m'a été faite : la mission passe affectée. 409 si déjà prise. */
    @PostMapping("/affectations/{affectationId}/accepter")
    public Mono<LivraisonResponse> accepter(@PathVariable UUID affectationId) {
        return AppelantPartenaire.identifiant().flatMap(id -> actions.accepter(id, affectationId));
    }

    /** Je refuse une offre qui m'a été faite. */
    @PostMapping("/affectations/{affectationId}/refuser")
    public Mono<AffectationResponse> refuser(@PathVariable UUID affectationId,
                                             @RequestParam(required = false) @Size(max = 300) String motif) {
        return AppelantPartenaire.identifiant().flatMap(id -> actions.refuser(id, affectationId, motif));
    }

    // --- Exécution de la course ---

    /** J'ai collecté le colis chez la boutique. */
    @PostMapping("/missions/{id}/collecte")
    public Mono<LivraisonResponse> collecter(@PathVariable UUID id) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> actions.collecter(partenaireId, id));
    }

    /** Je pars en livraison : un code de remise part à l'acheteur. */
    @PostMapping("/missions/{id}/en-livraison")
    public Mono<LivraisonResponse> demarrer(@PathVariable UUID id) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> actions.demarrer(partenaireId, id));
    }

    /** Je fais renvoyer le code à l'acheteur (non reçu). */
    @PostMapping("/missions/{id}/renvoyer-code")
    public Mono<LivraisonResponse> renvoyer(@PathVariable UUID id) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> actions.renvoyerCode(partenaireId, id));
    }

    /** Je saisis le code dicté par l'acheteur : si correct, la mission est livrée. */
    @PostMapping("/missions/{id}/remettre")
    public Mono<LivraisonResponse> remettre(@PathVariable UUID id,
                                            @Valid @RequestBody RemiseRequest demande) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> actions.remettre(partenaireId, id, demande.code()));
    }

    /** Je signale une tentative de remise échouée (absent, adresse introuvable…). */
    @PostMapping("/missions/{id}/echec")
    public Mono<LivraisonResponse> echouer(@PathVariable UUID id,
                                           @RequestParam(required = false) @Size(max = 300) String motif) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> actions.echouer(partenaireId, id, motif));
    }

    /** Je transmets la position courante de mon livreur pendant la course. 204 ; 409 hors course. */
    @PostMapping("/missions/{id}/position")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> position(@PathVariable UUID id, @Valid @RequestBody PositionRequest req) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> actions.signalerPosition(partenaireId, id, req));
    }
}
