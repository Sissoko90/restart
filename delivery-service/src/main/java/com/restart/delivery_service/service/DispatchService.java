package com.restart.delivery_service.service;

import com.restart.delivery_service.client.ClientGeo;
import com.restart.delivery_service.entities.Affectation;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutAffectation;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.StatutValidation;
import com.restart.delivery_service.enums.TypePrestation;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.AffectationRepository;
import com.restart.delivery_service.repository.ColisRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import com.restart.delivery_service.util.Distance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * L'affectation d'une mission à un livreur — manuelle (admin) ou auto.
 *
 * <h2>Offrir n'est pas affecter</h2>
 *
 * Dispatcher crée des <b>offres</b> ({@code affectation} OFFERTE), pas une
 * affectation ferme. La mission ne passe {@code AFFECTEE} qu'à l'ACCEPTATION, et
 * une seule offre peut aboutir : l'acceptation est protégée par un verrou
 * optimiste ({@code WHERE statut='OFFERTE'}) ET par l'index unique partiel en
 * base (une seule {@code ACCEPTEE} par mission). Deux livreurs qui acceptent en
 * même temps : le premier gagne, le second reçoit un conflit. C'est le modèle
 * « diffusion puis premier arrivé », sûr parce que la course est tranchée en base.
 *
 * <h2>Le score auto : zone, capacité, proximité</h2>
 *
 * Le classement s'appuie sur ce que delivery SAIT : rattachement de zone,
 * capacité disponible, et — depuis que l'appli livreur transmet sa position
 * ({@link PositionLivreurService}) — la PROXIMITÉ du livreur au point de
 * collecte. La proximité se mesure en TEMPS ROUTIER réel (matrice geo,
 * {@code POST /internal/geo/matrice}) : préférer le livreur à 5 min de route
 * plutôt que celui à 2 km à vol d'oiseau mais bloqué de l'autre côté du fleuve.
 * Quand geo est injoignable ou ne couvre pas un candidat, on RETOMBE sur le vol
 * d'oiseau (haversine local) : un dispatch sans temps routier reste un dispatch.
 * Un livreur sans position fraîche n'a pas de bonus de proximité, mais reste
 * candidat : la proximité est un INDICE de plus, pas une barrière. Tout est
 * pondéré par une règle VERSIONNÉE (poids + rayons + version en configuration).
 *
 * <h2>Zone = indice, pas barrière (flotte interne)</h2>
 *
 * La correspondance de zone est un fort bonus de score, non une contrainte dure
 * pour la flotte interne : l'imposer pourrait ne laisser AUCUN candidat et
 * immobiliser une livraison déjà payée. Les contraintes DURES sont l'activité,
 * la capacité et la compatibilité véhicule/poids — celles dont la violation
 * rendrait la mission infaisable, pas seulement sous-optimale.
 */
@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final LivraisonRepository livraisons;
    private final AffectationRepository affectations;
    private final LivreurRepository livreurs;
    private final VehiculeRepository vehicules;
    private final PartenaireRepository partenaires;
    private final ColisRepository colis;
    private final MachineDeLivraison machine;
    private final PositionLivreurService positions;
    private final ClientGeo geo;
    private final WebhookPartenaireService webhooks;

    private final long offreTtlSecondes;
    private final int broadcastMax;
    private final double poidsZone;
    private final double poidsCharge;
    private final double poidsProximite;
    private final double proximiteRayonMetres;
    private final double proximiteRayonMinutes;
    private final String versionRegle;

    public DispatchService(LivraisonRepository livraisons, AffectationRepository affectations,
                           LivreurRepository livreurs, VehiculeRepository vehicules,
                           PartenaireRepository partenaires, ColisRepository colis,
                           MachineDeLivraison machine, PositionLivreurService positions,
                           ClientGeo geo, WebhookPartenaireService webhooks,
                           @Value("${delivery.dispatch.offre-ttl-secondes:900}") long offreTtlSecondes,
                           @Value("${delivery.dispatch.broadcast-max:5}") int broadcastMax,
                           @Value("${delivery.dispatch.poids-zone:100}") double poidsZone,
                           @Value("${delivery.dispatch.poids-charge:50}") double poidsCharge,
                           @Value("${delivery.dispatch.poids-proximite:120}") double poidsProximite,
                           @Value("${delivery.dispatch.proximite-rayon-metres:5000}") double proximiteRayonMetres,
                           @Value("${delivery.dispatch.proximite-rayon-minutes:20}") double proximiteRayonMinutes,
                           @Value("${delivery.dispatch.version:v1}") String versionRegle) {
        this.livraisons = livraisons;
        this.affectations = affectations;
        this.livreurs = livreurs;
        this.vehicules = vehicules;
        this.partenaires = partenaires;
        this.colis = colis;
        this.machine = machine;
        this.positions = positions;
        this.geo = geo;
        this.webhooks = webhooks;
        this.offreTtlSecondes = offreTtlSecondes;
        this.broadcastMax = broadcastMax;
        this.poidsZone = poidsZone;
        this.poidsCharge = poidsCharge;
        this.poidsProximite = poidsProximite;
        this.proximiteRayonMetres = proximiteRayonMetres;
        this.proximiteRayonMinutes = proximiteRayonMinutes;
        this.versionRegle = versionRegle;
    }

    // ------------------------------------------------------------------
    // Dispatch manuel (admin)
    // ------------------------------------------------------------------

    /** Offre une mission à un livreur précis (flotte interne). */
    @Transactional
    public Mono<Affectation> offrirAuLivreur(UUID deliveryId, UUID livreurId, String parQui) {
        return missionDispatchable(deliveryId)
                .then(livreurs.findById(livreurId)
                        .switchIfEmpty(Mono.error(DeliveryException.introuvable())))
                .flatMap(l -> {
                    if (Boolean.FALSE.equals(l.getActif())) {
                        return Mono.error(DeliveryException.conflit("Livreur inactif"));
                    }
                    // On n'OFFRE pas une mission à un livreur dont les pièces n'ont pas
                    // été validées par l'admin. Le dispatch auto l'exclut déjà en amont
                    // (requête candidats filtrée sur VALIDE) ; ce chemin MANUEL doit
                    // appliquer la même règle, sinon un dispatcheur contournerait la
                    // validation en ciblant un livreur EN_ATTENTE / REJETE.
                    if (l.getStatutValidation() != StatutValidation.VALIDE) {
                        return Mono.error(DeliveryException.conflit(
                                "Livreur non validé par l'administration : offre refusée"));
                    }
                    return enregistrerOffre(deliveryId, TypePrestation.INTERNAL_FLEET,
                            l.getId(), null, null, null, parQui);
                });
    }

    /** Offre une mission à un prestataire tiers (géré). */
    @Transactional
    public Mono<Affectation> offrirAuPartenaire(UUID deliveryId, UUID partenaireId, String parQui) {
        return missionDispatchable(deliveryId)
                .then(partenaires.findById(partenaireId)
                        .switchIfEmpty(Mono.error(DeliveryException.introuvable())))
                .flatMap(p -> {
                    if (Boolean.FALSE.equals(p.getActif())) {
                        return Mono.error(DeliveryException.conflit("Partenaire inactif"));
                    }
                    return enregistrerOffre(deliveryId, TypePrestation.PARTNER_MANAGED,
                            null, p.getId(), null, null, parQui)
                            .flatMap(offre -> webhooks.enfiler(p.getId(), "offre.creee",
                                            java.util.Map.of(
                                                    "evenement", "offre.creee",
                                                    "offreId", offre.getId(),
                                                    "deliveryId", deliveryId,
                                                    "expireLe", String.valueOf(offre.getExpireLe())))
                                    .thenReturn(offre));
                });
    }

    // ------------------------------------------------------------------
    // Dispatch auto (flotte interne)
    // ------------------------------------------------------------------

    /**
     * Diffuse la mission aux meilleurs candidats de la flotte interne. Crée
     * jusqu'à {@code broadcast-max} offres OFFERTE expirables. Ne touche PAS au
     * statut de la mission : elle reste {@code PRETE_RETRAIT} jusqu'à une
     * acceptation. Rend la liste des offres (vide si aucun candidat — la mission
     * reste dispatchable, un humain tranchera).
     */
    @Transactional
    public Mono<List<Affectation>> dispatcherAuto(UUID deliveryId, String parQui) {
        return missionDispatchable(deliveryId).flatMap(mission ->
                dejaSollicites(deliveryId).flatMap(exclus ->
                        poidsTotalColis(deliveryId).flatMap(poids ->
                                livreurs.candidats(TypePrestation.INTERNAL_FLEET.name())
                                        .filter(c -> !exclus.contains(c.getId()))
                                        .flatMap(c -> estCompatible(c, poids)
                                                .flatMap(ok -> ok ? Mono.just(c) : Mono.empty()))
                                        .collectList()
                                        .flatMap(candidats -> proximitesDepuisCollecte(mission, candidats)
                                                .flatMap(proximites -> creerOffresClassees(
                                                        mission, candidats, proximites, parQui))))));
    }

    /**
     * La proximité de chaque candidat au point de collecte — TEMPS ROUTIER réel
     * quand geo répond (matrice {@code POST /internal/geo/matrice}), vol d'oiseau
     * en repli pour les candidats que geo n'a pas couverts. Carte vide quand la
     * mission n'a pas de coordonnées de collecte (boutique sans pin) ou qu'aucun
     * candidat n'a de position fraîche : la proximité ne joue alors pour personne,
     * le reste du score départage.
     *
     * <p>Une seule lecture Redis des positions, puis un seul appel geo pour tout le
     * vivier. Chaque {@link Proximite} porte son propre rayon d'échelle (minutes ou
     * mètres), si bien que le barème compare des bonus homogènes dans {@code [0,
     * poids]} même quand le vivier mêle candidats « temps routier » et candidats
     * « vol d'oiseau ».
     */
    private Mono<java.util.Map<UUID, Proximite>> proximitesDepuisCollecte(Livraison mission,
                                                                          List<Livreur> candidats) {
        if (mission.getCollecteLatitude() == null || mission.getCollecteLongitude() == null) {
            return Mono.just(java.util.Map.of());
        }
        double collLat = mission.getCollecteLatitude();
        double collLng = mission.getCollecteLongitude();
        List<UUID> ids = candidats.stream().map(Livreur::getId).toList();

        return positions.positionsFraiches(ids).flatMap(posParId -> {
            if (posParId.isEmpty()) {
                return Mono.just(java.util.Map.of());
            }
            // Ordre figé : on aligne la réponse geo (par index) sur ces origines.
            List<UUID> ordre = new ArrayList<>(posParId.keySet());
            List<double[]> origines = ordre.stream().map(posParId::get).toList();

            return geo.trajetsVers(origines, collLat, collLng).map(trajets -> {
                java.util.Map<UUID, Proximite> proximites = new java.util.HashMap<>();
                boolean aligne = trajets.size() == ordre.size();
                for (int i = 0; i < ordre.size(); i++) {
                    UUID id = ordre.get(i);
                    ClientGeo.EstimationTrajet t = aligne ? trajets.get(i) : null;
                    if (t != null && Double.isFinite(t.dureeMinutes())) {
                        // Temps routier réel : le meilleur signal de proximité.
                        proximites.put(id, new Proximite(t.dureeMinutes(), proximiteRayonMinutes));
                    } else {
                        // Repli vol d'oiseau quand geo n'a pas couvert ce candidat.
                        double[] c = posParId.get(id);
                        double d = Distance.haversineMetres(collLat, collLng, c[0], c[1]);
                        if (Double.isFinite(d)) {
                            proximites.put(id, new Proximite(d, proximiteRayonMetres));
                        }
                    }
                }
                return proximites;
            });
        });
    }

    private Mono<List<Affectation>> creerOffresClassees(Livraison mission, List<Livreur> candidats,
                                                        java.util.Map<UUID, Proximite> proximites, String parQui) {
        if (candidats.isEmpty()) {
            log.info("Dispatch auto : aucun candidat pour la mission {} — reste dispatchable",
                    mission.getReferenceUnique());
            return Mono.just(List.of());
        }
        List<Livreur> classes = candidats.stream()
                .sorted(Comparator.comparingDouble((Livreur l) -> score(mission, l, proximites.get(l.getId())))
                        .reversed()
                        // Départage déterministe : à score égal, un ordre stable
                        // évite qu'un même vivier produise des diffusions
                        // différentes d'un passage à l'autre.
                        .thenComparing(Livreur::getId))
                .limit(Math.max(1, broadcastMax))
                .toList();

        List<Mono<Affectation>> offres = new ArrayList<>();
        for (int i = 0; i < classes.size(); i++) {
            Livreur l = classes.get(i);
            offres.add(enregistrerOffre(mission.getId(), TypePrestation.INTERNAL_FLEET,
                    l.getId(), null, BigDecimal.valueOf(score(mission, l, proximites.get(l.getId()))),
                    i + 1, parQui));
        }
        return Flux.concat(offres).collectList();
    }

    // ------------------------------------------------------------------
    // Réponse à une offre
    // ------------------------------------------------------------------

    /**
     * Un livreur accepte une offre. La mission passe {@code AFFECTEE}, les
     * ressources sont posées, sa charge augmente, et les offres sœurs sont
     * closes — le tout dans UNE transaction.
     *
     * <p>Conflit (409) si l'offre n'est plus OFFERTE ou si une autre offre de la
     * même mission a déjà été acceptée (course perdue, tranchée par l'index
     * unique partiel).
     */
    @Transactional
    public Mono<Livraison> accepter(UUID affectationId, String authUserId, RoleDeTransition role) {
        return affectations.findById(affectationId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(offre -> verifierAccepteur(offre, authUserId, role, true)
                        .then(affectations.accepter(offre.getId()))
                        .flatMap(lignes -> {
                            if (lignes == 0) {
                                return Mono.error(DeliveryException.conflit(
                                        "Offre déjà close (acceptée, refusée ou expirée)"));
                            }
                            return finaliserAcceptation(offre, authUserId);
                        }))
                // L'index unique partiel (une seule ACCEPTEE par mission) tranche
                // deux acceptations simultanées d'offres distinctes : la seconde
                // écriture échoue ici, et c'est un conflit, pas une erreur serveur.
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(DeliveryException.conflit(
                                "Mission déjà affectée à un autre livreur")));
    }

    private Mono<Livraison> finaliserAcceptation(Affectation offre, String authUserId) {
        UUID livreurId = offre.getLivreurId();
        UUID deliveryId = offre.getDeliveryId();

        return gardeLivreurDispatchable(livreurId)
                .then(livraisons.findById(deliveryId))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> vehiculeDe(livreurId)
                        .flatMap(vehiculeId -> livraisons.assignerRessources(
                                        deliveryId, livreurId, offre.getPartenaireId(),
                                        vehiculeId.orElse(null))
                                .then(machine.faireAvancer(mission, StatutLivraison.AFFECTEE,
                                        authUserId, RoleDeTransition.LIVREUR, "Offre acceptée"))))
                .flatMap(affectee -> ajusterChargeSiLivreur(livreurId)
                        .then(affectations.expirerAutresOffres(deliveryId, offre.getId()))
                        .thenReturn(affectee));
    }

    /** Un livreur / partenaire refuse explicitement. */
    @Transactional
    public Mono<Affectation> refuser(UUID affectationId, String authUserId,
                                     RoleDeTransition role, String motif) {
        return affectations.findById(affectationId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(offre -> verifierAccepteur(offre, authUserId, role, false)
                        .then(affectations.refuser(offre.getId(), motif))
                        .flatMap(lignes -> lignes == 0
                                ? Mono.error(DeliveryException.conflit("Offre déjà close"))
                                : affectations.findById(offre.getId())));
    }

    /**
     * Le SYSTÈME d'un partenaire accepte une offre PARTNER_MANAGED qui lui a été
     * faite. Même machinerie que l'acceptation livreur (finalisation, clôture des
     * offres sœurs, verrou d'unicité), mais la portée est scellée sur le partenaire
     * : l'offre doit porter CE partenaire, sinon 404 (IDOR). Le prestataire exécute
     * la course : rôle {@code LIVREUR} dans la machine, acteur {@code partenaire:<id>}.
     */
    @Transactional
    public Mono<Livraison> accepterPartenaire(UUID affectationId, UUID partenaireId) {
        return affectations.findById(affectationId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(offre -> verifierPartenaire(offre, partenaireId)
                        .then(affectations.accepter(offre.getId()))
                        .flatMap(lignes -> lignes == 0
                                ? Mono.error(DeliveryException.conflit(
                                        "Offre déjà close (acceptée, refusée ou expirée)"))
                                : finaliserAcceptation(offre, "partenaire:" + partenaireId)))
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(DeliveryException.conflit(
                                "Mission déjà affectée à un autre prestataire")));
    }

    /** Le SYSTÈME d'un partenaire refuse une offre qui lui a été faite. 404 hors périmètre. */
    @Transactional
    public Mono<Affectation> refuserPartenaire(UUID affectationId, UUID partenaireId, String motif) {
        return affectations.findById(affectationId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(offre -> verifierPartenaire(offre, partenaireId)
                        .then(affectations.refuser(offre.getId(), motif))
                        .flatMap(lignes -> lignes == 0
                                ? Mono.error(DeliveryException.conflit("Offre déjà close"))
                                : affectations.findById(offre.getId())));
    }

    /**
     * L'offre appartient-elle bien à ce partenaire ? Sinon 404 — on ne confirme
     * jamais l'existence d'une offre faite à un autre (IDOR). Une offre sans
     * {@code partenaire_id} (offre livreur) n'est pas acceptable par cette voie.
     */
    private Mono<Void> verifierPartenaire(Affectation offre, UUID partenaireId) {
        if (offre.getPartenaireId() == null || !offre.getPartenaireId().equals(partenaireId)) {
            return Mono.error(DeliveryException.introuvable());
        }
        return Mono.empty();
    }

    // ------------------------------------------------------------------
    // Réaffectation (admin / dispatcheur)
    // ------------------------------------------------------------------

    /**
     * RÉAFFECTE une mission déjà affectée : la retire à son livreur et la remet au
     * vivier ({@code AFFECTEE → PRETE_RETRAIT}), prête à être redispatchée (manuel
     * ou auto). Pour le dispatcheur quand un livreur a un problème (panne, accident,
     * retard) et qu'il faut qu'« un autre livreur le rejoigne » sans perdre la
     * livraison.
     *
     * <h3>Possible seulement avant la collecte</h3>
     *
     * On n'autorise la reprise qu'au stade {@code AFFECTEE} : une fois le colis
     * COLLECTE, il est physiquement chez le livreur — le reprendre est une opération
     * terrain, pas un clic. Tout autre statut → 409.
     *
     * <h3>Trois gestes dans UNE transaction</h3>
     *
     * (1) la transition par la machine — qui, au passage, LIBÈRE la charge du
     * livreur (sortie du suivi) et purge sa position ; (2) la révocation des
     * affectations encore vives (l'{@code ACCEPTEE} comprise) pour rouvrir l'index
     * unique partiel ; (3) l'effacement des ressources posées (livreur / véhicule /
     * partenaire). L'ancien partenaire, s'il y en avait un, est averti (best-effort).
     */
    @Transactional
    public Mono<Livraison> reaffecter(UUID deliveryId, String parQui, String motif) {
        String raison = (motif == null || motif.isBlank())
                ? "Réaffectation par l'administration"
                : motif;
        return livraisons.findById(deliveryId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> {
                    if (mission.getStatut() != StatutLivraison.AFFECTEE) {
                        return Mono.error(DeliveryException.conflit(
                                "Réaffectation possible seulement sur une mission AFFECTEE "
                                        + "(pas encore collectée) — statut " + mission.getStatut()));
                    }
                    UUID ancienPartenaire = mission.getPartenaireId();
                    return machine.faireAvancer(mission, StatutLivraison.PRETE_RETRAIT,
                                    parQui, RoleDeTransition.ADMIN, raison)
                            .flatMap(prete -> affectations.revoquerActives(deliveryId)
                                    .then(livraisons.assignerRessources(deliveryId, null, null, null))
                                    .then(webhooks.enfiler(ancienPartenaire, "mission.reaffectee",
                                            java.util.Map.of(
                                                    "evenement", "mission.reaffectee",
                                                    "deliveryId", deliveryId,
                                                    "motif", raison)))
                                    .then(livraisons.findById(deliveryId)));
                });
    }

    // ------------------------------------------------------------------
    // Garde-fous & utilitaires
    // ------------------------------------------------------------------

    /** La mission existe et est au stade où on peut l'offrir ({@code PRETE_RETRAIT}). */
    private Mono<Livraison> missionDispatchable(UUID deliveryId) {
        return livraisons.findById(deliveryId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> mission.getStatut() == StatutLivraison.PRETE_RETRAIT
                        ? Mono.just(mission)
                        : Mono.error(DeliveryException.conflit(
                                "Mission non dispatchable (statut " + mission.getStatut() + ")")));
    }

    /**
     * Les livreurs déjà sollicités pour CETTE mission (offerte, acceptée,
     * refusée ou expirée) : on ne les re-sollicite pas dans le même tour.
     */
    private Mono<Set<UUID>> dejaSollicites(UUID deliveryId) {
        return affectations.findByDeliveryId(deliveryId)
                .map(Affectation::getLivreurId)
                .filter(id -> id != null)
                .collect(Collectors.toSet());
    }

    private Mono<Long> poidsTotalColis(UUID deliveryId) {
        return colis.findByDeliveryId(deliveryId)
                .map(c -> c.getPoidsGrammes() == null ? 0L : c.getPoidsGrammes().longValue())
                .reduce(0L, Long::sum);
    }

    /**
     * Compatibilité véhicule/poids : contrainte DURE, mais seulement quand on
     * peut la prouver. Poids inconnu, pas de véhicule rattaché, ou capacité non
     * saisie → on n'exclut pas (on ne refuse pas sur une donnée absente).
     */
    private Mono<Boolean> estCompatible(Livreur livreur, long poidsTotal) {
        if (poidsTotal <= 0 || livreur.getVehiculeId() == null) {
            return Mono.just(true);
        }
        return vehicules.findById(livreur.getVehiculeId())
                .map(v -> v.getCapacitePoidsGrammes() == null
                        || poidsTotal <= v.getCapacitePoidsGrammes())
                .defaultIfEmpty(true);
    }

    /**
     * Le score versionné : zone (bonus) + capacité disponible + proximité. Plus
     * haut = mieux. {@code prox} est la proximité du livreur au point de collecte
     * (null s'il n'a pas de position fraîche — proximité inconnue, aucun bonus),
     * chacune portant son rayon d'échelle (temps routier en minutes, ou vol
     * d'oiseau en mètres).
     */
    private double score(Livraison mission, Livreur livreur, Proximite prox) {
        double s = 0d;
        if (mission.getZoneId() != null && mission.getZoneId().equals(livreur.getZoneBaseId())) {
            s += poidsZone;
        }
        Integer cap = livreur.getCapaciteMax();
        if (cap != null && cap > 0) {
            int charge = livreur.getChargeCourante() == null ? 0 : livreur.getChargeCourante();
            double libre = Math.max(0, cap - charge) / (double) cap;
            s += poidsCharge * libre;
        } else {
            // Capacité non plafonnée / inconnue : terme neutre, ni favorisé ni pénalisé.
            s += poidsCharge * 0.5d;
        }
        s += prox == null ? 0d : bonusProximite(prox.mesure(), prox.rayon(), poidsProximite);
        return s;
    }

    /**
     * La proximité d'un candidat au point de collecte, avec SON rayon d'échelle :
     * temps routier (minutes, rayon en minutes) quand geo répond, sinon vol
     * d'oiseau (mètres, rayon en mètres). En portant son rayon, chaque mesure se
     * présente au barème {@link #bonusProximite} comme un bonus déjà normalisé dans
     * {@code [0, poids]} — ce dernier n'a pas à savoir laquelle il reçoit.
     */
    private record Proximite(double mesure, double rayon) {
    }

    /**
     * Le bonus de proximité : PLEIN au point de collecte, décroît linéairement
     * jusqu'à zéro au rayon, nul au-delà. Nul aussi quand la distance est inconnue
     * (livreur sans position fraîche) : un candidat sans position n'est ni
     * favorisé ni exclu, il est simplement départagé par le reste du score. Un
     * bonus toujours positif ou nul, jamais une pénalité — la proximité relève
     * (comme la zone) et n'abaisse personne. Statique et pur : testable seul.
     */
    static double bonusProximite(Double distanceMetres, double rayonMetres, double poids) {
        // Non finie (NaN, ±∞) = proximité inconnue, PAS un score géant : un NaN
        // remonterait en tête du tri (Double.compare classe NaN au sommet) et
        // ferait échouer BigDecimal.valueOf(NaN) à l'enregistrement de l'offre.
        // Une seule position aberrante ne doit jamais fausser ni casser le dispatch.
        if (distanceMetres == null || !Double.isFinite(distanceMetres) || rayonMetres <= 0) {
            return 0d;
        }
        double proche = Math.max(0d, 1d - distanceMetres / rayonMetres);
        return poids * proche;
    }

    /**
     * Autorise l'accepteur. Un livreur ne répond qu'à SES offres (sinon 404,
     * pas 403 : on ne révèle pas l'existence d'une offre hors périmètre).
     * L'admin peut répondre pour le compte d'un partenaire (portail partenaire
     * différé en P4).
     *
     * <p>{@code exigerActif} : l'ACCEPTATION revérifie que le livreur est toujours
     * actif. Il l'était quand l'offre a été créée, mais il a pu être désactivé
     * (banni, suspendu) entre-temps ; sans ce contrôle, une offre en vol
     * permettrait d'affecter une mission à un livreur désormais inactif. Le REFUS
     * ne l'exige pas : un livreur désactivé doit pouvoir décliner ses offres en
     * cours.
     */
    private Mono<Void> verifierAccepteur(Affectation offre, String authUserId,
                                         RoleDeTransition role, boolean exigerActif) {
        if (role == RoleDeTransition.ADMIN) {
            return Mono.empty();
        }
        if (role == RoleDeTransition.LIVREUR && offre.getLivreurId() != null) {
            return livreurs.findById(offre.getLivreurId())
                    .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                    .flatMap(l -> {
                        if (authUserId == null || !authUserId.equals(l.getAuthUserId())) {
                            return Mono.error(DeliveryException.introuvable());
                        }
                        if (exigerActif && Boolean.FALSE.equals(l.getActif())) {
                            return Mono.error(DeliveryException.conflit(
                                    "Livreur inactif : acceptation refusée"));
                        }
                        // Même garde que l'activité : un livreur dont la validation a été
                        // retirée (pièces resoumises après une modification, ou rejet
                        // admin) ne peut plus accepter une offre en vol.
                        if (exigerActif && l.getStatutValidation() != StatutValidation.VALIDE) {
                            return Mono.error(DeliveryException.conflit(
                                    "Livreur non validé : acceptation refusée"));
                        }
                        return Mono.<Void>empty();
                    });
        }
        return Mono.error(DeliveryException.acteurNonAutorise(
                role.name(), "réponse à une offre d'affectation"));
    }

    /**
     * Garde DÉFINITIVE côté acceptation : au moment de poser les ressources, un
     * livreur rattaché à l'offre doit être actif ET validé par l'admin. {@link
     * #verifierAccepteur} couvre déjà le livreur qui accepte LUI-MÊME, mais une
     * acceptation PAR UN ADMIN (rôle {@code ADMIN}) court-circuite cette garde ; on
     * la rejoue donc ici, sur le chemin commun à TOUTES les acceptations, pour
     * qu'aucune voie n'affecte une mission à un livreur non vérifié. {@code
     * livreurId} nul (offre {@code PARTNER_MANAGED}) = rien à garder — c'est le
     * partenaire qui exécute, pas un livreur de notre flotte.
     */
    private Mono<Void> gardeLivreurDispatchable(UUID livreurId) {
        if (livreurId == null) {
            return Mono.empty();
        }
        return livreurs.findById(livreurId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(l -> {
                    if (Boolean.FALSE.equals(l.getActif())) {
                        return Mono.<Void>error(DeliveryException.conflit(
                                "Livreur inactif : affectation refusée"));
                    }
                    if (l.getStatutValidation() != StatutValidation.VALIDE) {
                        return Mono.<Void>error(DeliveryException.conflit(
                                "Livreur non validé : affectation refusée"));
                    }
                    return Mono.<Void>empty();
                });
    }

    private Mono<java.util.Optional<UUID>> vehiculeDe(UUID livreurId) {
        if (livreurId == null) {
            return Mono.just(java.util.Optional.empty());
        }
        return livreurs.findById(livreurId)
                .flatMap(l -> {
                    UUID vehiculeId = l.getVehiculeId();
                    if (vehiculeId == null) {
                        // Pas de véhicule rattaché : légitime (coursier sans
                        // véhicule enregistré, mission qui n'en exige pas).
                        return Mono.just(java.util.Optional.<UUID>empty());
                    }
                    // Un véhicule INDISPONIBLE ne doit JAMAIS être lié à une
                    // mission. Le dispatch a pu retenir le livreur avant que son
                    // véhicule tombe en panne, ou l'admin l'a immobilisé depuis.
                    // On exige actif = TRUE ET etat = ACTIF ET statut_validation =
                    // VALIDE : trois verrous censés aller de pair mais qui peuvent
                    // diverger (une réactivation côté partenaire remet actif sans
                    // resynchroniser l'état ; un véhicule partenaire non encore validé
                    // par l'admin ne doit pas rouler) — on reste donc fail-closed. On
                    // REFUSE (409) plutôt que de livrer avec un véhicule inutilisable
                    // ou non vérifié. Référence pendante (véhicule supprimé) : aucune
                    // liaison, pas de refus.
                    return vehicules.findById(vehiculeId)
                            .flatMap(v -> (Boolean.TRUE.equals(v.getActif())
                                            && v.getEtat() == com.restart.delivery_service.enums.EtatVehicule.ACTIF
                                            && v.getStatutValidation() == com.restart.delivery_service.enums.StatutValidation.VALIDE)
                                    ? Mono.just(java.util.Optional.of(vehiculeId))
                                    : Mono.<java.util.Optional<UUID>>error(DeliveryException.conflit(
                                            "Véhicule indisponible (inactif, en panne ou non validé) : affectation refusée")))
                            .defaultIfEmpty(java.util.Optional.empty());
                })
                .defaultIfEmpty(java.util.Optional.empty());
    }

    private Mono<Integer> ajusterChargeSiLivreur(UUID livreurId) {
        return livreurId == null ? Mono.just(0) : livreurs.ajusterCharge(livreurId, 1);
    }

    private Mono<Affectation> enregistrerOffre(UUID deliveryId, TypePrestation type,
                                               UUID livreurId, UUID partenaireId,
                                               BigDecimal score, Integer rang, String parQui) {
        Affectation offre = new Affectation();
        offre.setDeliveryId(deliveryId);
        offre.setTypePrestation(type);
        offre.setLivreurId(livreurId);
        offre.setPartenaireId(partenaireId);
        offre.setStatut(StatutAffectation.OFFERTE);
        offre.setOffertLe(LocalDateTime.now());
        offre.setExpireLe(LocalDateTime.now().plusSeconds(offreTtlSecondes));
        offre.setScore(score);
        offre.setRang(rang);
        offre.setMotif("Dispatch " + (rang == null ? "manuel" : "auto " + versionRegle) + " par " + parQui);
        offre.preparerAvantEcriture();
        // Aucun setId : l'identifiant est produit par la base (voir BaseEntity).
        return affectations.save(offre);
    }
}
