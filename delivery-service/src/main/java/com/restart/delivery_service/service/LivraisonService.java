package com.restart.delivery_service.service;

import com.restart.delivery_service.client.ClientGeo;
import com.restart.delivery_service.dto.request.PositionRequest;
import com.restart.delivery_service.dto.response.AffectationResponse;
import com.restart.delivery_service.dto.response.ApercuMissionResponse;
import com.restart.delivery_service.dto.response.EtaResponse;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.PositionResponse;
import com.restart.delivery_service.dto.response.ReglementLigneResponse;
import com.restart.delivery_service.dto.response.ItineraireResponse;
import com.restart.delivery_service.dto.response.LivreurResponse;
import com.restart.delivery_service.dto.response.OffreLivreurResponse;
import com.restart.delivery_service.dto.response.PointTrace;
import com.restart.delivery_service.dto.response.SuiviActifResponse;
import com.restart.delivery_service.dto.response.SuiviResponse;
import com.restart.delivery_service.entities.Affectation;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.ReglementLigne;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.AffectationRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.ReglementLigneRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * La couche applicative des livraisons : lectures sous portée, transitions du
 * livreur, et délégations vers les moteurs (dispatch, preuve, règlement).
 *
 * <h2>La portée est vérifiée ICI, avant toute action</h2>
 *
 * Un acheteur ne voit que SA mission ; un livreur n'agit que sur SA course. Hors
 * périmètre, on renvoie 404 (règle IDOR : ne pas révéler l'existence d'une
 * mission qu'on ne porte pas), jamais 403. Les contrôleurs n'embarquent aucune
 * règle de portée : ils passent l'identité du jeton, le service tranche.
 *
 * <h2>Les moteurs restent séparés</h2>
 *
 * Ce service n'implémente ni le dispatch, ni l'OTP, ni le règlement : il les
 * ORCHESTRE. Chaque moteur garde sa logique et ses garde-fous ; ici on relie
 * l'appel HTTP à l'identité et on projette le résultat en réponse.
 */
@Service
public class LivraisonService {

    private final LivraisonRepository livraisons;
    private final AffectationRepository affectations;
    private final ReglementLigneRepository reglements;
    private final LivreurRepository livreurs;
    private final MachineDeLivraison machine;
    private final DispatchService dispatch;
    private final PreuveService preuves;
    private final ReglementService reglement;
    private final SuiviService suivi;
    private final ClientGeo geo;
    private final DetecteurDeProximite proximite;
    private final PositionLivreurService positionsLivreur;
    private final WebhookPartenaireService webhooks;

    public LivraisonService(LivraisonRepository livraisons, AffectationRepository affectations,
                            ReglementLigneRepository reglements, LivreurRepository livreurs,
                            MachineDeLivraison machine, DispatchService dispatch,
                            PreuveService preuves, ReglementService reglement, SuiviService suivi,
                            ClientGeo geo, DetecteurDeProximite proximite,
                            PositionLivreurService positionsLivreur,
                            WebhookPartenaireService webhooks) {
        this.livraisons = livraisons;
        this.affectations = affectations;
        this.reglements = reglements;
        this.livreurs = livreurs;
        this.machine = machine;
        this.dispatch = dispatch;
        this.preuves = preuves;
        this.reglement = reglement;
        this.suivi = suivi;
        this.geo = geo;
        this.proximite = proximite;
        this.positionsLivreur = positionsLivreur;
        this.webhooks = webhooks;
    }

    // ================================================================
    // Acheteur / livreur (public)
    // ================================================================

    /** Voir une mission : l'acheteur destinataire OU le livreur affecté. 404 sinon. */
    public Mono<LivraisonResponse> voir(UUID id, String sub) {
        return chargerPourAcheteurOuLivreur(id, sub).map(LivraisonService::versLivraison);
    }

    /** Suivre la livraison de MA commande. 404 si ce n'est pas la mienne. */
    public Mono<LivraisonResponse> parCommande(UUID commandeId, String sub) {
        return livraisons.findByCommandeId(commandeId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> estAcheteur(mission, sub)
                        ? Mono.just(mission)
                        : Mono.error(DeliveryException.introuvable()))
                .map(LivraisonService::versLivraison);
    }

    /** Le livreur collecte le colis chez la boutique ({@code AFFECTEE→COLLECTEE}). */
    public Mono<LivraisonResponse> collecter(UUID id, String sub) {
        return chargerPourLivreur(id, sub)
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.COLLECTEE,
                        sub, RoleDeTransition.LIVREUR, "Colis collecté"))
                .map(LivraisonService::versLivraison);
    }

    /** Le livreur signale un échec de remise ({@code EN_LIVRAISON→ECHOUEE}). */
    public Mono<LivraisonResponse> echouer(UUID id, String sub, String motif) {
        return chargerPourLivreur(id, sub)
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.ECHOUEE,
                        sub, RoleDeTransition.LIVREUR,
                        motif == null || motif.isBlank() ? "Tentative échouée" : motif))
                .map(LivraisonService::versLivraison);
    }

    /** Le livreur accepte une offre : la mission passe {@code AFFECTEE}. */
    public Mono<LivraisonResponse> accepterOffre(UUID affectationId, String sub) {
        return dispatch.accepter(affectationId, sub, RoleDeTransition.LIVREUR)
                .map(LivraisonService::versLivraison);
    }

    /** Le livreur refuse une offre. */
    public Mono<AffectationResponse> refuserOffre(UUID affectationId, String sub, String motif) {
        return dispatch.refuser(affectationId, sub, RoleDeTransition.LIVREUR, motif)
                .map(LivraisonService::versAffectation);
    }

    // Portée IDOR des 3 gestes OTP ci-dessous : contrairement à collecter()/echouer()
    // qui vérifient la propriété livreur ICI (chargerPourLivreur), ces méthodes
    // délèguent à PreuveService, qui impose le MÊME contrôle via chargerEnPortee
    // (livreur affecté OU admin, sinon 404). NE PAS retirer ce contrôle en aval
    // sans le réintroduire ici : sinon un livreur agirait sur la course d'un autre.

    /** Le livreur part en livraison : OTP émis vers l'acheteur. */
    public Mono<LivraisonResponse> demarrer(UUID id, String sub) {
        return preuves.demarrerLivraison(id, sub, RoleDeTransition.LIVREUR)
                .map(LivraisonService::versLivraison);
    }

    /** Le livreur fait renvoyer le code à l'acheteur. */
    public Mono<LivraisonResponse> renvoyerCode(UUID id, String sub) {
        return preuves.renvoyerCode(id, sub, RoleDeTransition.LIVREUR)
                .map(LivraisonService::versLivraison);
    }

    /** Le livreur saisit le code : si correct, la mission passe {@code LIVREE}. */
    public Mono<LivraisonResponse> remettre(UUID id, String sub, String code) {
        return preuves.verifierEtRemettre(id, code, sub, RoleDeTransition.LIVREUR)
                .map(LivraisonService::versLivraison);
    }

    // --- Suivi temps réel (P3) ---

    /**
     * Le livreur affecté transmet sa position courante. Refusé en 404 hors
     * périmètre (règle IDOR), et en 409 si la mission n'est pas EN COURSE : une
     * position n'a de sens qu'entre l'affectation et la remise. Le stockage lui-
     * même (Redis, éphémère) est délégué à {@code SuiviService}.
     */
    public Mono<Void> enregistrerPosition(UUID id, String sub, PositionRequest req) {
        return chargerPourLivreur(id, sub)
                .flatMap(mission -> mission.getStatut().suiviPertinent()
                        ? suivi.ecrire(mission.getId(), req)
                                .then(proximite.evaluer(mission, req.latitude(), req.longitude()))
                        : Mono.error(DeliveryException.conflit(
                                "Position hors course : statut " + mission.getStatut())));
    }

    // ================================================================
    // Portail livreur : découvrir ses offres et ses missions
    // ================================================================

    /**
     * Le profil du livreur connecté. 404 si l'appelant n'est pas un livreur
     * enregistré — c'est ce que le portail interroge pour savoir s'il a lieu d'être.
     */
    public Mono<LivreurResponse> monProfilLivreur(String sub) {
        // Mono VIDE si l'appelant n'est pas livreur : le contrôleur en fait un 204
        // (sonde de chargement, absence normale), et non un 404.
        return livreurs.findByAuthUserId(sub)
                .map(l -> new LivreurResponse(l.getId(), l.getNom(),
                        !Boolean.FALSE.equals(l.getActif()),
                        l.getTypePrestation() == null ? null : l.getTypePrestation().name()));
    }

    /**
     * Les offres encore ouvertes du livreur connecté, chacune avec un APERÇU
     * grossier de sa mission (sans donnée personnelle de l'acheteur : l'offre est
     * diffusée à plusieurs candidats qui n'ont pas encore pris la course). 404 si
     * l'appelant n'est pas un livreur ; liste vide (200) s'il n'a aucune offre en
     * cours. {@code concatMap} garde l'ordre (les plus récentes d'abord).
     *
     * <p>Trois garde-fous ici :
     * <ul>
     *   <li>un livreur DÉSACTIVÉ ne reçoit aucune offre (liste vide, pas d'erreur) :
     *       il n'est de toute façon pas candidat au dispatch ;</li>
     *   <li>on ne projette qu'un APERÇU ({@link ApercuMissionResponse}) — adresse,
     *       destinataire, téléphone et coordonnées restent cachés jusqu'à
     *       l'acceptation ;</li>
     *   <li>défense en profondeur : seule une mission ENCORE {@code PRETE_RETRAIT}
     *       est proposée. Une offre {@code OFFERTE} dont la mission est déjà partie
     *       (acceptée ailleurs, annulée) — si le balayage des offres sœurs a raté —
     *       n'apparaît pas comme acceptable.</li>
     * </ul>
     */
    public Flux<OffreLivreurResponse> mesOffres(String sub) {
        return livreurs.findByAuthUserId(sub)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMapMany(l -> Boolean.FALSE.equals(l.getActif())
                        ? Flux.empty()
                        : affectations.offresEnCoursDuLivreur(l.getId())
                                .concatMap(offre -> livraisons.findById(offre.getDeliveryId())
                                        .filter(mission -> mission.getStatut() == StatutLivraison.PRETE_RETRAIT)
                                        .map(mission -> new OffreLivreurResponse(
                                                versAffectation(offre), versApercu(mission)))));
    }

    /**
     * Les missions ACTIVES du livreur connecté (affectée, collectée, en livraison).
     * 404 si l'appelant n'est pas un livreur ; liste vide s'il n'a pas de course en
     * cours. Les états terminaux en sont exclus — c'est la vue « ce que je fais là ».
     */
    public Flux<LivraisonResponse> mesMissions(String sub) {
        return livreurs.findByAuthUserId(sub)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMapMany(l -> livraisons.missionsActivesDuLivreur(l.getId()))
                .map(LivraisonService::versLivraison);
    }

    /**
     * Le livreur signale SA position courante (indépendamment d'une mission), pour
     * le classement du dispatch par proximité. L'identité vient du jeton : on
     * résout le profil livreur par {@code authUserId}. 404 si l'appelant n'est pas
     * un livreur connu — l'endpoint n'a de sens que pour la flotte. On n'exige ni
     * mission en cours (un livreur disponible a une position utile au dispatch) ni
     * statut actif (un livreur inactif n'est de toute façon pas candidat).
     */
    public Mono<Void> enregistrerPositionLivreur(String sub, PositionRequest req) {
        return livreurs.findByAuthUserId(sub)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(livreur -> positionsLivreur.signaler(
                        livreur.getId(), req.latitude(), req.longitude()));
    }

    /**
     * La dernière position connue de la mission : l'acheteur destinataire OU le
     * livreur affecté (404 sinon). Vide tant qu'aucune position n'a été relevée.
     */
    public Mono<PositionResponse> positionCourante(UUID id, String sub) {
        // Même frontière qu'à l'écriture et qu'à l'ETA : une position n'est servie
        // que tant que le suivi est pertinent. Si une purge best-effort a échoué,
        // une position périmée peut survivre jusqu'au TTL — ce filtre garantit
        // qu'elle n'est jamais rendue hors course (défense en profondeur).
        return chargerPourAcheteurOuLivreur(id, sub)
                .filter(mission -> mission.getStatut().suiviPertinent())
                .flatMap(mission -> suivi.derniere(mission.getId()));
    }

    /**
     * L'estimation d'arrivée : de la dernière position du livreur vers la
     * destination, par le routage de geo. 404 hors périmètre (IDOR). Rendu vide
     * — pas d'erreur — hors des états de suivi, sans position relevée, sans
     * coordonnée de destination, ou si geo est injoignable : un ETA best-effort
     * est une aide à l'affichage, pas une promesse.
     */
    public Mono<EtaResponse> etaCourante(UUID id, String sub) {
        return chargerPourAcheteurOuLivreur(id, sub)
                .filter(mission -> mission.getStatut().suiviPertinent())
                .flatMap(mission -> suivi.derniere(mission.getId())
                        .flatMap(pos -> etaDepuis(mission, pos)));
    }

    /**
     * L'état du suivi en UN appel : statut (toujours), et — si la mission est dans
     * la fenêtre de suivi — la dernière position et l'ETA calculé depuis elle. La
     * position est lue UNE fois et sert aussi à l'ETA, pour ne pas doubler l'accès
     * Redis d'un écran qui rafraîchit en boucle. 404 hors périmètre (IDOR).
     */
    public Mono<SuiviResponse> suivi(UUID id, String sub) {
        return chargerPourAcheteurOuLivreur(id, sub).flatMap(mission -> {
            StatutLivraison statut = mission.getStatut();
            SuiviResponse.Destination destination = destinationDe(mission);
            if (!statut.suiviPertinent()) {
                // Hors fenêtre : ni position, ni ETA, ni piste (purgée à la sortie
                // de course) — mais le statut et la destination restent utiles.
                return Mono.just(new SuiviResponse(statut, false, null, null, destination, List.of()));
            }
            // La piste est lue d'abord (liste toujours émise, vide si rien), puis la
            // position UNE fois, qui sert aussi à l'ETA. Tout part en un seul appel.
            return suivi.trace(mission.getId()).flatMap(trace ->
                    suivi.derniere(mission.getId())
                            .flatMap(pos -> etaDepuis(mission, pos)
                                    .map(eta -> new SuiviResponse(statut, true, pos, eta, destination, trace))
                                    .defaultIfEmpty(new SuiviResponse(statut, true, pos, null, destination, trace)))
                            .defaultIfEmpty(new SuiviResponse(statut, true, null, null, destination, trace)));
        });
    }

    /**
     * Le REJEU de la piste durable : le trajet réellement parcouru, du départ à la
     * remise, relu depuis la base. À la différence de la piste de l'agrégat
     * {@code /suivi} (Redis, éphémère, utile pendant la course), celle-ci SURVIT à
     * la fin de la mission — pour revoir un trajet après coup, instruire un litige,
     * prouver un passage. 404 hors périmètre (l'acheteur destinataire OU le livreur
     * affecté, règle IDOR) ; liste vide tant qu'aucun point n'a été archivé.
     *
     * <p>Pas de filtre sur le statut, au contraire du suivi en direct : l'intérêt
     * du rejeu est justement de regarder une course TERMINÉE.
     */
    public Mono<List<PointTrace>> rejeuTrace(UUID id, String sub) {
        return chargerPourAcheteurOuLivreur(id, sub)
                .flatMap(mission -> suivi.rejeu(mission.getId()));
    }

    /**
     * L'itinéraire routier de la position courante du livreur vers la destination,
     * pour tracer la route sur la carte. 404 hors périmètre (IDOR). Vide — pas
     * d'erreur — hors des états de suivi, sans position relevée, sans coordonnée de
     * destination, ou si geo est injoignable : le tracé est une aide à l'affichage.
     *
     * <p>Endpoint DISTINCT de l'agrégat {@code /suivi} : il appelle le routage de
     * geo (coûteux), donc l'écran le rafraîchit à une cadence plus lente que la
     * position — on ne recalcule pas la route à chaque relevé.
     */
    public Mono<ItineraireResponse> itineraireCourant(UUID id, String sub) {
        return chargerPourAcheteurOuLivreur(id, sub)
                .filter(mission -> mission.getStatut().suiviPertinent())
                .flatMap(mission -> {
                    if (mission.getDestLatitude() == null || mission.getDestLongitude() == null) {
                        return Mono.empty();
                    }
                    return suivi.derniere(mission.getId())
                            .flatMap(pos -> geo.itineraire(pos.latitude(), pos.longitude(),
                                            mission.getDestLatitude(), mission.getDestLongitude())
                                    .map(LivraisonService::versItineraire));
                });
    }

    private static ItineraireResponse versItineraire(ClientGeo.EstimationItineraire est) {
        List<ItineraireResponse.Point> points = est.geometrie().stream()
                .map(p -> new ItineraireResponse.Point(p.lat(), p.lng()))
                .toList();
        return new ItineraireResponse(est.distanceKm(), est.dureeMinutes(), est.source(), points);
    }

    /** Le point d'arrivée figé sur la mission, ou null si aucune coordonnée. */
    private static SuiviResponse.Destination destinationDe(Livraison mission) {
        return mission.getDestLatitude() != null && mission.getDestLongitude() != null
                ? new SuiviResponse.Destination(mission.getDestLatitude(), mission.getDestLongitude())
                : null;
    }

    /**
     * L'ETA bâti sur une position DÉJÀ lue : destination connue + routage geo.
     * Vide si la destination n'a pas de coordonnées ou si geo est muet (best-
     * effort). Isolé pour que {@link #etaCourante} et {@link #suivi} calculent
     * l'ETA de la même façon à partir d'une position.
     */
    private Mono<EtaResponse> etaDepuis(Livraison mission, PositionResponse pos) {
        if (mission.getDestLatitude() == null || mission.getDestLongitude() == null) {
            return Mono.empty();
        }
        return geo.trajet(pos.latitude(), pos.longitude(),
                        mission.getDestLatitude(), mission.getDestLongitude())
                .map(est -> versEta(est, pos.majLe()));
    }

    private static EtaResponse versEta(ClientGeo.EstimationTrajet est, Instant positionLe) {
        // Arrivée estimée = maintenant + la durée de route. On arrondit à la
        // seconde : la minute décimale de geo n'a pas vocation à devenir un
        // instant à la milliseconde près côté acheteur.
        Instant arrivee = Instant.now().plusSeconds(Math.round(est.dureeMinutes() * 60));
        return new EtaResponse(est.distanceKm(), est.dureeMinutes(), arrivee,
                est.source(), positionLe);
    }

    // ================================================================
    // Administration
    // ================================================================

    public Mono<LivraisonResponse> voirAdmin(UUID id) {
        return livraisons.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(LivraisonService::versLivraison);
    }

    /**
     * Le suivi en direct vu de la console d'exploitation : même agrégat que
     * {@link #suivi(UUID, String)} (statut, position, ETA, destination, piste),
     * mais SANS le contrôle de périmètre IDOR — l'admin n'est ni l'acheteur ni le
     * livreur affecté, il supervise toutes les missions. 404 si la mission
     * n'existe pas. Hors fenêtre de suivi : statut + destination seuls, ni
     * position ni ETA ni piste (purgés à la sortie de course), comme côté acheteur.
     */
    public Mono<SuiviResponse> suiviAdmin(UUID id) {
        return livraisons.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> {
                    StatutLivraison statut = mission.getStatut();
                    SuiviResponse.Destination destination = destinationDe(mission);
                    if (!statut.suiviPertinent()) {
                        return Mono.just(new SuiviResponse(statut, false, null, null, destination, List.of()));
                    }
                    return suivi.trace(mission.getId()).flatMap(trace ->
                            suivi.derniere(mission.getId())
                                    .flatMap(pos -> etaDepuis(mission, pos)
                                            .map(eta -> new SuiviResponse(statut, true, pos, eta, destination, trace))
                                            .defaultIfEmpty(new SuiviResponse(statut, true, pos, null, destination, trace)))
                                    .defaultIfEmpty(new SuiviResponse(statut, true, null, null, destination, trace)));
                });
    }

    /**
     * La carte « toutes missions » de la console : chaque mission dans la fenêtre
     * de suivi, avec sa dernière position (lue en Redis) et sa destination. Vue
     * d'ensemble — ni ETA ni piste par mission (trop coûteux pour un écran qui
     * n'affiche que des pastilles ; le détail reste à un clic). Les positions sont
     * lues en parallèle borné ; une mission sans relevé sort avec une position
     * nulle (la carte ne la situe pas, mais elle reste comptée).
     */
    public Flux<SuiviActifResponse> suiviActifs() {
        return livraisons.missionsEnSuivi(PLAFOND_SUIVI_ACTIFS)
                .flatMap(mission -> suivi.derniere(mission.getId())
                        .map(pos -> versSuiviActif(mission, pos))
                        .defaultIfEmpty(versSuiviActif(mission, null)), 8);
    }

    private static SuiviActifResponse versSuiviActif(Livraison mission, PositionResponse pos) {
        return new SuiviActifResponse(mission.getId(), mission.getReferenceUnique(),
                mission.getStatut(), pos, destinationDe(mission), mission.getLivreurId());
    }

    /** Plafond de la carte d'ensemble : un écran d'exploitation, pas un export. */
    private static final int PLAFOND_SUIVI_ACTIFS = 200;

    public Flux<LivraisonResponse> lister(StatutLivraison statut, int page, int taille) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.max(1, Math.min(200, taille)));
        Flux<Livraison> source = (statut == null)
                ? livraisons.findAllByOrderByCreatedAtDesc(pageable)
                : livraisons.findByStatutOrderByCreatedAtDesc(statut, pageable);
        return source.map(LivraisonService::versLivraison);
    }

    /** La boutique a préparé le colis : la mission devient dispatchable. */
    public Mono<LivraisonResponse> marquerPrete(UUID id, String parQui) {
        return livraisons.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.PRETE_RETRAIT,
                        parQui, RoleDeTransition.ADMIN, "Colis prêt au retrait"))
                .map(LivraisonService::versLivraison);
    }

    public Mono<AffectationResponse> dispatchManuelLivreur(UUID id, UUID livreurId, String parQui) {
        return dispatch.offrirAuLivreur(id, livreurId, parQui).map(LivraisonService::versAffectation);
    }

    public Mono<AffectationResponse> dispatchManuelPartenaire(UUID id, UUID partenaireId, String parQui) {
        return dispatch.offrirAuPartenaire(id, partenaireId, parQui)
                .map(LivraisonService::versAffectation);
    }

    public Mono<List<AffectationResponse>> dispatchAuto(UUID id, String parQui) {
        return dispatch.dispatcherAuto(id, parQui)
                .map(offres -> offres.stream().map(LivraisonService::versAffectation).toList());
    }

    /**
     * Réaffecte une mission AFFECTEE : la reprend à son livreur et la remet au
     * vivier (redispatchable). Délègue au moteur de dispatch, projette l'état remis.
     */
    public Mono<LivraisonResponse> reaffecter(UUID id, String parQui, String motif) {
        return dispatch.reaffecter(id, parQui, motif).map(LivraisonService::versLivraison);
    }

    public Mono<LivraisonResponse> cloturer(UUID id, String parQui) {
        return reglement.cloturer(id, parQui, RoleDeTransition.ADMIN)
                .map(LivraisonService::versLivraison);
    }

    public Mono<LivraisonResponse> annuler(UUID id, String parQui, String motif) {
        String raison = motif == null || motif.isBlank() ? "Annulée par l'administration" : motif;
        return livraisons.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.ANNULEE,
                        parQui, RoleDeTransition.ADMIN, raison))
                // Si la mission était confiée à un partenaire, on l'en avertit
                // (enfiler ignore un partenaireId nul). Best-effort.
                .flatMap(annulee -> webhooks.enfiler(annulee.getPartenaireId(), "mission.annulee",
                                java.util.Map.of(
                                        "evenement", "mission.annulee",
                                        "deliveryId", annulee.getId(),
                                        "motif", raison))
                        .thenReturn(annulee))
                .map(LivraisonService::versLivraison);
    }

    public Flux<AffectationResponse> affectationsDe(UUID id) {
        return affectations.findByDeliveryId(id).map(LivraisonService::versAffectation);
    }

    public Flux<ReglementLigneResponse> reglementsDe(UUID id) {
        return reglements.findByDeliveryId(id).map(LivraisonService::versReglement);
    }

    // ================================================================
    // Portée (IDOR) & projections
    // ================================================================

    private Mono<Livraison> chargerPourAcheteurOuLivreur(UUID id, String sub) {
        return livraisons.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> {
                    if (estAcheteur(mission, sub)) {
                        return Mono.just(mission);
                    }
                    return estLivreurAffecte(mission, sub)
                            .flatMap(ok -> ok ? Mono.just(mission)
                                    : Mono.error(DeliveryException.introuvable()));
                });
    }

    private Mono<Livraison> chargerPourLivreur(UUID id, String sub) {
        return livraisons.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> estLivreurAffecte(mission, sub)
                        .flatMap(ok -> ok ? Mono.just(mission)
                                : Mono.error(DeliveryException.introuvable())));
    }

    private static boolean estAcheteur(Livraison mission, String sub) {
        return sub != null && sub.equals(mission.getAuthUserId());
    }

    private Mono<Boolean> estLivreurAffecte(Livraison mission, String sub) {
        if (mission.getLivreurId() == null || sub == null) {
            return Mono.just(false);
        }
        return livreurs.findById(mission.getLivreurId())
                .map(l -> sub.equals(l.getAuthUserId()))
                .defaultIfEmpty(false);
    }

    static LivraisonResponse versLivraison(Livraison l) {
        return new LivraisonResponse(
                l.getId(), l.getReferenceUnique(), l.getCommandeId(),
                l.getStatut() == null ? null : l.getStatut().name(),
                l.getOrigine() == null ? null : l.getOrigine().name(),
                l.getTypePrestation() == null ? null : l.getTypePrestation().name(),
                l.getPriorite() == null ? 0 : l.getPriorite(),
                l.getAuthUserId(), l.getBoutiqueId(),
                l.getLivreurId(), l.getPartenaireId(), l.getVehiculeId(), l.getZoneId(),
                new LivraisonResponse.Collecte(l.getCollectePays(), l.getCollecteVille(),
                        l.getCollecteAdresse(), l.getCollecteLatitude(), l.getCollecteLongitude()),
                new LivraisonResponse.Destination(l.getDestDestinataire(), l.getDestTelephone(),
                        l.getDestPays(), l.getDestVille(), l.getDestAdresse(), l.getDestCommune(),
                        l.getDestQuartier(), l.getDestRepere(), l.getDestLatitude(),
                        l.getDestLongitude()),
                l.getDistanceEstimeeM(), l.getDureeEstimeeS(),
                l.getTarifClient(), l.getRemunerationPartenaire(), l.getDevise(),
                new LivraisonResponse.Horodatages(l.getConfirmeeLe(), l.getPreteLe(),
                        l.getAffecteeLe(), l.getCollecteeLe(), l.getEnLivraisonLe(), l.getLivreeLe(),
                        l.getClotureeLe(), l.getAnnuleeLe(), l.getEchoueeLe(), l.getRetourLe()));
    }

    /**
     * L'aperçu grossier d'une mission pour une offre : d'où vers quelle
     * ville/commune, distance et rémunération — SANS destinataire, téléphone,
     * adresse exacte, coordonnées ni identité de l'acheteur. C'est la projection
     * servie AVANT acceptation (voir {@link ApercuMissionResponse}).
     */
    static ApercuMissionResponse versApercu(Livraison l) {
        return new ApercuMissionResponse(
                l.getId(), l.getReferenceUnique(),
                l.getStatut() == null ? null : l.getStatut().name(),
                l.getTypePrestation() == null ? null : l.getTypePrestation().name(),
                l.getPriorite() == null ? 0 : l.getPriorite(),
                new ApercuMissionResponse.Collecte(l.getCollectePays(), l.getCollecteVille()),
                new ApercuMissionResponse.Destination(l.getDestPays(), l.getDestVille(), l.getDestCommune()),
                l.getDistanceEstimeeM(), l.getDureeEstimeeS(),
                l.getRemunerationPartenaire(), l.getDevise());
    }

    static AffectationResponse versAffectation(Affectation a) {
        return new AffectationResponse(
                a.getId(), a.getDeliveryId(),
                a.getTypePrestation() == null ? null : a.getTypePrestation().name(),
                a.getLivreurId(), a.getPartenaireId(),
                a.getStatut() == null ? null : a.getStatut().name(),
                a.getOffertLe(), a.getExpireLe(), a.getReponduLe(),
                a.getScore(), a.getRang(), a.getMotif());
    }

    static ReglementLigneResponse versReglement(ReglementLigne r) {
        return new ReglementLigneResponse(
                r.getId(), r.getDeliveryId(), r.getBeneficiaireType(),
                r.getLivreurId(), r.getPartenaireId(),
                r.getMontantBrut(), r.getMontantBonus(), r.getMontantPenalites(), r.getMontantNet(),
                r.getDevise(), r.getStatut() == null ? null : r.getStatut().name(),
                r.getReference());
    }
}
