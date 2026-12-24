package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.PositionRequest;
import com.restart.delivery_service.dto.response.AffectationResponse;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Les ACTIONS entrantes de l'API machine-à-machine du partenaire : répondre aux
 * offres, exécuter la course (collecter, partir, remettre par OTP, échouer) et
 * signaler la position de son livreur.
 *
 * <h2>Le partenaire est le PRESTATAIRE</h2>
 *
 * Une mission PARTNER_MANAGED n'a pas de livreur de la flotte interne : c'est le
 * système du partenaire qui la pilote. Il agit donc au titre {@code LIVREUR}
 * (prestataire, voir {@code RoleDeTransition}) ; le registre garde l'acteur réel
 * (« partenaire:&lt;id&gt; »). La machine à états reste seule maîtresse des
 * transitions permises — on ne force aucun passage ici.
 *
 * <h2>Portée scellée sur le partenaire, IDOR-safe</h2>
 *
 * Le {@code partenaireId} vient du principal (authentifié par clé + secret), pas
 * d'un paramètre. Toute action est refusée en 404 hors de ses missions / offres
 * — jamais 403, qui confirmerait l'existence d'une course qu'il ne porte pas.
 */
@Service
public class PartnerApiActionService {

    private final LivraisonRepository livraisons;
    private final MachineDeLivraison machine;
    private final DispatchService dispatch;
    private final PreuveService preuves;
    private final SuiviService suivi;
    private final DetecteurDeProximite proximite;

    public PartnerApiActionService(LivraisonRepository livraisons, MachineDeLivraison machine,
                                   DispatchService dispatch, PreuveService preuves,
                                   SuiviService suivi, DetecteurDeProximite proximite) {
        this.livraisons = livraisons;
        this.machine = machine;
        this.dispatch = dispatch;
        this.preuves = preuves;
        this.suivi = suivi;
        this.proximite = proximite;
    }

    // --- Réponse aux offres ---

    /** J'accepte une offre qui m'a été faite : la mission passe {@code AFFECTEE}. 409 si prise. */
    public Mono<LivraisonResponse> accepter(UUID partenaireId, UUID affectationId) {
        return dispatch.accepterPartenaire(affectationId, partenaireId)
                .map(LivraisonService::versLivraison);
    }

    /** Je refuse une offre qui m'a été faite. */
    public Mono<AffectationResponse> refuser(UUID partenaireId, UUID affectationId, String motif) {
        return dispatch.refuserPartenaire(affectationId, partenaireId, motif)
                .map(LivraisonService::versAffectation);
    }

    // --- Exécution de la course ---

    /** J'ai collecté le colis chez la boutique ({@code AFFECTEE→COLLECTEE}). */
    public Mono<LivraisonResponse> collecter(UUID partenaireId, UUID missionId) {
        return chargerPourPartenaire(missionId, partenaireId)
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.COLLECTEE,
                        "partenaire:" + partenaireId, RoleDeTransition.LIVREUR, "Colis collecté"))
                .map(LivraisonService::versLivraison);
    }

    /** Je pars en livraison : un code de remise part à l'acheteur. */
    public Mono<LivraisonResponse> demarrer(UUID partenaireId, UUID missionId) {
        return preuves.demarrerLivraisonPartenaire(missionId, partenaireId)
                .map(LivraisonService::versLivraison);
    }

    /** Je fais renvoyer le code à l'acheteur (non reçu). */
    public Mono<LivraisonResponse> renvoyerCode(UUID partenaireId, UUID missionId) {
        return preuves.renvoyerCodePartenaire(missionId, partenaireId)
                .map(LivraisonService::versLivraison);
    }

    /** Je saisis le code dicté par l'acheteur : si correct, la mission est livrée. */
    public Mono<LivraisonResponse> remettre(UUID partenaireId, UUID missionId, String code) {
        return preuves.verifierEtRemettrePartenaire(missionId, code, partenaireId)
                .map(LivraisonService::versLivraison);
    }

    /** Je signale une tentative de remise échouée (absent, adresse introuvable…). */
    public Mono<LivraisonResponse> echouer(UUID partenaireId, UUID missionId, String motif) {
        return chargerPourPartenaire(missionId, partenaireId)
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.ECHOUEE,
                        "partenaire:" + partenaireId, RoleDeTransition.LIVREUR,
                        motif == null || motif.isBlank() ? "Tentative échouée" : motif))
                .map(LivraisonService::versLivraison);
    }

    // --- Suivi temps réel ---

    /**
     * Je transmets la position courante de mon livreur pendant la course. 404 hors
     * périmètre ; 409 si la mission n'est pas en cours (rien à suivre). Le stockage
     * (Redis, éphémère + piste durable sous-échantillonnée) est délégué à
     * {@code SuiviService} ; la détection « livreur proche » à {@code DetecteurDeProximite}.
     */
    public Mono<Void> signalerPosition(UUID partenaireId, UUID missionId, PositionRequest req) {
        return chargerPourPartenaire(missionId, partenaireId)
                .flatMap(mission -> mission.getStatut().suiviPertinent()
                        ? suivi.ecrire(mission.getId(), req)
                                .then(proximite.evaluer(mission, req.latitude(), req.longitude()))
                        : Mono.error(DeliveryException.conflit(
                                "Position hors course : statut " + mission.getStatut())));
    }

    /**
     * Charge une mission et vérifie qu'elle est bien confiée à CE partenaire. 404
     * sinon (IDOR). Même garde que {@code PartnerApiLectureService.mission}, côté
     * écriture.
     */
    private Mono<Livraison> chargerPourPartenaire(UUID missionId, UUID partenaireId) {
        return livraisons.findById(missionId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> partenaireId.equals(mission.getPartenaireId())
                        ? Mono.just(mission)
                        : Mono.error(DeliveryException.introuvable()));
    }
}
