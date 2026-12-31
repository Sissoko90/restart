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

    /** Les types média attendus pour les pièces d'un véhicule de flotte. */
    private static final String TYPE_CARTE_GRISE = "CARTE_GRISE";
    private static final String TYPE_VIGNETTE = "VIGNETTE";
    private static final String TYPE_STATIONNEMENT = "STATIONNEMENT";

    private final PartenaireRepository partenaires;
    private final LivreurRepository livreurs;
    private final VehiculeRepository vehicules;
    private final FleetService flotte;
    private final com.restart.delivery_service.client.ClientMedia media;

    public PartenaireFlotteService(PartenaireRepository partenaires,
                                   LivreurRepository livreurs,
                                   VehiculeRepository vehicules,
                                   FleetService flotte,
                                   com.restart.delivery_service.client.ClientMedia media) {
        this.partenaires = partenaires;
        this.livreurs = livreurs;
        this.vehicules = vehicules;
        this.flotte = flotte;
        this.media = media;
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
                verifierLivreur(req.livreurId(), partId)
                        // Les scans joints doivent appartenir au partenaire (il les a
                        // téléversés) et porter le bon type. Fail-closed : media
                        // indisponible → 503, pièce d'autrui/type faux → 400.
                        .then(media.exigerProprietaire(sub, piecesVehicule(
                                req.carteGriseRef(), req.vignetteRef(), req.stationnementRef())))
                        .then(Mono.defer(() ->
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
                // PROPRIÉTÉ D'ABORD (IDOR) : on charge le véhicule scopé au partenaire ;
                // un véhicule d'autrui rend 404 AVANT tout contrôle métier. Sans cela,
                // exigerPermisSiVoiture compterait les conducteurs du véhicule d'AUTRUI et
                // un 409 servirait d'oracle cross-tenant face au 404 de l'UPDATE gardé. La
                // fiche stockée sert aussi à ne re-vérifier QUE les scans réellement
                // modifiés (une référence posée par l'admin et inchangée n'appartient pas
                // forcément au partenaire — la re-vérifier bloquerait à tort).
                return vehicules.findById(id)
                        .filter(v -> partId.equals(v.getPartenaireId()))
                        .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                        .flatMap(stocke -> verifierLivreur(req.livreurId(), partId)
                        .then(media.exigerProprietaire(sub, piecesVehiculeChangees(stocke, req)))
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
                                        : Mono.error(DeliveryException.introuvable())))));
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

    /**
     * La carte {@code documentId → type attendu} des scans d'un véhicule. On n'y met
     * que les références renseignées (une entrée nulle ferait échouer {@code Map.of}) ;
     * {@code exigerProprietaire} sait sauter une carte vide.
     */
    private static java.util.Map<String, String> piecesVehicule(
            String carteGriseRef, String vignetteRef, String stationnementRef) {
        java.util.Map<String, String> pieces = new java.util.LinkedHashMap<>();
        ajouterSiPresent(pieces, carteGriseRef, TYPE_CARTE_GRISE);
        ajouterSiPresent(pieces, vignetteRef, TYPE_VIGNETTE);
        ajouterSiPresent(pieces, stationnementRef, TYPE_STATIONNEMENT);
        return pieces;
    }

    /**
     * Les seuls scans RÉELLEMENT modifiés (différents de la fiche stockée) à
     * re-vérifier : un champ laissé tel quel — y compris une référence posée par
     * l'admin — n'est pas re-contrôlé, car il n'appartient pas forcément au
     * partenaire et le re-vérifier bloquerait une modification légitime.
     */
    private static java.util.Map<String, String> piecesVehiculeChangees(
            com.restart.delivery_service.entities.Vehicule stocke, VehiculeDuPartenaire req) {
        // D'abord refuser toute collision sur l'ÉTAT RÉSULTANT : les trois champs
        // soumis forment l'état final du véhicule (UPDATE complet). Un même document
        // ne peut pas y occuper deux champs — même si l'un n'a pas changé, car on ne
        // re-vérifie pas les champs inchangés et la collision passerait sinon
        // inaperçue. refuserCollision (via ajouterSiPresent) lève 400 au besoin.
        java.util.Map<String, String> resultant = new java.util.LinkedHashMap<>();
        ajouterSiPresent(resultant, req.carteGriseRef(), TYPE_CARTE_GRISE);
        ajouterSiPresent(resultant, req.vignetteRef(), TYPE_VIGNETTE);
        ajouterSiPresent(resultant, req.stationnementRef(), TYPE_STATIONNEMENT);

        // Puis ne VÉRIFIER auprès de media QUE les scans réellement modifiés : une
        // référence posée par l'admin et inchangée n'appartient pas forcément au
        // partenaire et la re-vérifier bloquerait à tort.
        java.util.Map<String, String> aVerifier = new java.util.LinkedHashMap<>();
        ajouterSiChange(aVerifier, req.carteGriseRef(), stocke.getCarteGriseRef(), TYPE_CARTE_GRISE);
        ajouterSiChange(aVerifier, req.vignetteRef(), stocke.getVignetteRef(), TYPE_VIGNETTE);
        ajouterSiChange(aVerifier, req.stationnementRef(), stocke.getStationnementRef(), TYPE_STATIONNEMENT);
        return aVerifier;
    }

    private static void ajouterSiPresent(java.util.Map<String, String> cible, String ref, String type) {
        if (ref != null && !ref.isBlank()) {
            refuserCollision(cible, ref, type);
        }
    }

    private static void ajouterSiChange(
            java.util.Map<String, String> cible, String ref, String stocke, String type) {
        if (ref != null && !ref.isBlank() && !ref.equals(stocke)) {
            refuserCollision(cible, ref, type);
        }
    }

    /**
     * Pose {@code ref → type} en refusant (400) qu'un MÊME document serve pour deux
     * pièces de types différents : clé = documentId, une collision écraserait
     * silencieusement le type attendu et la pièce non retenue ne serait pas vérifiée.
     */
    private static void refuserCollision(java.util.Map<String, String> cible, String ref, String type) {
        String precedent = cible.putIfAbsent(ref, type);
        if (precedent != null && !precedent.equals(type)) {
            throw com.restart.delivery_service.exception.RefusExplique.demandeInvalide(
                    "Un même document ne peut pas servir pour deux pièces différentes");
        }
    }
}
