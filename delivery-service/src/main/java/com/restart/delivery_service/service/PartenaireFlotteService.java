package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.FleetRequests.VehiculeCreate;
import com.restart.delivery_service.dto.request.PartenaireFlotteRequests.MajLivreurDuPartenaire;
import com.restart.delivery_service.dto.request.PartenaireFlotteRequests.VehiculeDuPartenaire;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La flotte EN LIBRE-SERVICE du partenaire : il enregistre, modifie et
 * (dés)active SES propres livreurs et véhicules depuis son portail.
 *
 * <h2>Le périmètre est imposé par le serveur, jamais par le client</h2>
 *
 * L'identité du partenaire vient TOUJOURS du jeton ({@code sub} → {@code authUserId}).
 * Le {@code partenaireId} des véhicules créés est le sien (jamais pris du corps) ;
 * un partenaire ne peut ni rattacher une ressource à un autre partenaire, ni se
 * faire passer pour la flotte interne. Les modifications passent par des UPDATE
 * gardés {@code WHERE partenaire_id = :sien} (IDOR-safe atomique) : une ressource
 * qui n'est pas la sienne rend {@code 0} ligne → 404 opaque, comme le portail
 * livreur. On réutilise {@link FleetService} pour les projections.
 *
 * <h2>Les livreurs n'entrent QUE par invitation</h2>
 *
 * Ce service ne CRÉE pas de livreur : un livreur étant un compte auth, le lier
 * exige le consentement de l'intéressé. L'ajout passe donc par le flux
 * d'invitation ({@code InvitationLivreurService}) ; ici, on ne fait que gérer les
 * livreurs DÉJÀ rattachés (modifier, (dés)activer) et les véhicules.
 *
 * <h2>Seul un partenaire APPROUVÉ et ACTIF gère sa flotte</h2>
 *
 * Une adhésion EN_ATTENTE/REFUSÉE, suspendue ({@code actif = FALSE}) ou anonymisée
 * (RGPD) n'ouvre pas la gestion de flotte — 404, même règle que le tableau de bord.
 */
@Service
public class PartenaireFlotteService {

    private final PartenaireRepository partenaires;
    private final LivreurRepository livreurs;
    private final VehiculeRepository vehicules;
    private final FleetService flotte;

    public PartenaireFlotteService(PartenaireRepository partenaires,
                                   LivreurRepository livreurs,
                                   VehiculeRepository vehicules,
                                   FleetService flotte) {
        this.partenaires = partenaires;
        this.livreurs = livreurs;
        this.vehicules = vehicules;
        this.flotte = flotte;
    }

    // ------------------------------------------------------------------
    // Livreurs (déjà rattachés : la CRÉATION passe par l'invitation)
    // ------------------------------------------------------------------

    /** Modifie un de MES livreurs (UPDATE gardé sur mon partenaire ; 404 sinon). */
    public Mono<LivreurDetail> modifierLivreur(String sub, UUID id, MajLivreurDuPartenaire req) {
        return resoudreId(sub).flatMap(partId ->
                verifierVehicule(req.vehiculeId(), partId)
                        // MÊMES garde-fous métier que le chemin admin (FleetService) :
                        // le portail partenaire affecte un véhicule (req.vehiculeId()),
                        // il doit donc refuser d'affecter une VOITURE à un livreur sans
                        // permis, et refuser un véhicule déjà tenu par un AUTRE livreur
                        // (un véhicule → un seul livreur). Sans cela, le partenaire
                        // contournait deux règles que l'admin applique. Le partenaire ne
                        // transmet pas de permis : on prend CELUI STOCKÉ sur le livreur.
                        // La lecture est scopée au partenaire (IDOR-safe) ; l'UPDATE
                        // final reste gardé WHERE partenaire_id = :sien. Le permis N'EST
                        // PAS éditable par le partenaire : on valide contre le permis
                        // STOCKÉ (vérifié par l'admin) — un partenaire ne peut pas
                        // auto-certifier une licence pour débloquer l'affectation d'une
                        // voiture. Pièce/permis/photo (identité & KYC) sont préservés :
                        // l'UPDATE partenaire ne touche pas ces colonnes.
                        .then(livreurs.findById(id)
                                .filter(l -> partId.equals(l.getPartenaireId()))
                                .switchIfEmpty(Mono.error(DeliveryException.introuvable())))
                        .flatMap(livreur -> flotte.validerPermis(req.vehiculeId(), livreur.getPermis())
                                .then(flotte.validerVehiculeLibre(req.vehiculeId(), id))
                                .then(livreurs.majExploitationDuPartenaire(id, partId, req.nom(),
                                        req.prenom(), req.telephone(), req.email(), req.zoneBaseId(),
                                        req.capaciteMax(), req.vehiculeId()))
                                .flatMap(lignes -> lignes > 0
                                        ? flotte.voirLivreur(id)
                                        : Mono.error(DeliveryException.introuvable()))));
    }

    /** Active ou désactive un de MES livreurs (404 si ce n'est pas le mien). */
    public Mono<LivreurDetail> definirActifLivreur(String sub, UUID id, boolean actif) {
        return resoudreId(sub).flatMap(partId ->
                livreurs.definirActifDuPartenaire(id, partId, actif)
                        .flatMap(lignes -> lignes > 0
                                ? flotte.voirLivreur(id)
                                : Mono.error(DeliveryException.introuvable())));
    }

    // ------------------------------------------------------------------
    // Véhicules
    // ------------------------------------------------------------------

    /** Mes véhicules (ceux rattachés à mon partenaire). */
    public Flux<Vehicule> mesVehicules(String sub) {
        return resoudreId(sub).flatMapMany(partId ->
                vehicules.findByPartenaireIdOrderByCreatedAtDesc(partId)
                        .map(FleetService::versVehicule));
    }

    /** Enregistre un véhicule rattaché à MON partenaire. */
    public Mono<Vehicule> ajouterVehicule(String sub, VehiculeDuPartenaire req) {
        return resoudreId(sub).flatMap(partId ->
                verifierLivreur(req.livreurId(), partId).then(Mono.defer(() ->
                        /* Numéro de flotte généré (nul → FleetService), numéros de
                           certification et couleur/photo absents du portail partenaire.
                           Le partenaire JOINT en revanche les scans (carte grise,
                           vignette, stationnement) ; le véhicule démarre EN_ATTENTE de
                           validation admin. */
                        flotte.creerVehicule(new VehiculeCreate(
                                null, req.type(), req.immatriculation(),
                                req.capacitePoidsGrammes(), null, null, null, null, null,
                                req.livreurId(), partId,
                                req.carteGriseRef(), req.vignetteRef(), req.stationnementRef()),
                                com.restart.delivery_service.enums.StatutValidation.EN_ATTENTE))));
    }

    /** Modifie un de MES véhicules (UPDATE gardé sur mon partenaire ; 404 sinon). */
    public Mono<Vehicule> modifierVehicule(String sub, UUID id, VehiculeDuPartenaire req) {
        return resoudreId(sub).flatMap(partId -> {
                // Type canonisé et validé (liste fermée, même règle que l'admin) : un
                // type inconnu rend 400. flatMap traduit l'exception en onError.
                String type = FleetService.canoniserType(req.type());
                // PROPRIÉTÉ D'ABORD (IDOR) : un véhicule qui n'est pas le mien rend 404
                // AVANT tout contrôle métier. Sans cela, exigerPermisSiVoiture compterait
                // les conducteurs du véhicule d'AUTRUI et un 409 (voiture + conducteur sans
                // permis) servirait d'oracle cross-tenant face au 404 de l'UPDATE gardé.
                return verifierVehicule(id, partId)
                        .then(verifierLivreur(req.livreurId(), partId))
                        // Invariant permis↔voiture (miroir du chemin livreur) : passer un
                        // véhicule en VOITURE, ou y rattacher un livreur, exige que chaque
                        // conducteur ait un permis vérifié. 409 sinon.
                        .then(flotte.exigerPermisSiVoiture(type, id, req.livreurId()))
                        .then(Mono.defer(() -> vehicules.majExploitationDuPartenaire(id, partId, type,
                                        req.immatriculation(), req.capacitePoidsGrammes(),
                                        req.carteGriseRef(), req.vignetteRef(), req.stationnementRef(),
                                        req.livreurId())
                                .flatMap(lignes -> lignes > 0
                                        ? flotte.voirVehicule(id)
                                        : Mono.error(DeliveryException.introuvable()))));
        });
    }

    /** Active ou désactive un de MES véhicules (404 si ce n'est pas le mien). */
    public Mono<Vehicule> definirActifVehicule(String sub, UUID id, boolean actif) {
        return resoudreId(sub).flatMap(partId ->
                vehicules.definirActifDuPartenaire(id, partId, actif)
                        .flatMap(lignes -> lignes > 0
                                ? flotte.voirVehicule(id)
                                : Mono.error(DeliveryException.introuvable())));
    }

    // ------------------------------------------------------------------
    // Périmètre
    // ------------------------------------------------------------------

    /**
     * L'identifiant de MON partenaire, à condition qu'il soit APPROUVÉ, ACTIF et
     * non anonymisé ; 404 sinon. Même règle opaque que le tableau de bord.
     */
    private Mono<UUID> resoudreId(String sub) {
        return partenaires.findByAuthUserId(sub)
                .filter(p -> p.getStatut() == StatutPartenaire.APPROUVE
                        && Boolean.TRUE.equals(p.getActif())
                        && p.getAnonymiseLe() == null)
                .map(Partenaire::getId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    /**
     * Vérifie qu'un véhicule de rattachement est bien celui du partenaire (sinon
     * 404). Un {@code null} ne rattache rien → rien à vérifier.
     */
    private Mono<Void> verifierVehicule(UUID vehiculeId, UUID partId) {
        if (vehiculeId == null) {
            return Mono.empty();
        }
        return vehicules.findById(vehiculeId)
                .filter(v -> partId.equals(v.getPartenaireId()))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .then();
    }

    /** Vérifie qu'un livreur de rattachement est bien celui du partenaire (sinon 404). */
    private Mono<Void> verifierLivreur(UUID livreurId, UUID partId) {
        if (livreurId == null) {
            return Mono.empty();
        }
        return livreurs.findById(livreurId)
                .filter(l -> partId.equals(l.getPartenaireId()))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .then();
    }
}
