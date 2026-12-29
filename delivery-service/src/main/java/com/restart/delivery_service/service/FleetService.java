package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.FleetRequests.LivreurUpdate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeCreate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeUpdate;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.enums.EtatVehicule;
import com.restart.delivery_service.enums.StatutValidation;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.exception.RefusExplique;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * La gestion de flotte (admin) : enregistrer, modifier, (dés)activer les livreurs
 * et les véhicules de SanKadi.
 *
 * <h2>On DÉSACTIVE, on ne supprime pas</h2>
 *
 * Un livreur et un véhicule sont référencés par des missions et des lignes de
 * règlement — des écritures à conserver. Les effacer casserait des références et
 * de l'historique comptable. « Retirer de la flotte » se fait donc par
 * {@code actif = FALSE} : le candidat sort du dispatch ({@code candidats} filtre
 * {@code actif = TRUE}) sans qu'aucune trace ne disparaisse. Même choix que la
 * boutique suspendue plutôt que supprimée, et que l'anonymisation RGPD.
 *
 * <h2>Le compte est l'autorité d'identité, pas delivery</h2>
 *
 * Créer un livreur RATTACHE un compte auth existant ({@code authUserId}) : son
 * unicité est gardée ici (409 si le compte est déjà livreur) ET par l'index
 * unique en base — deux créations concurrentes ne produisent pas deux livreurs
 * pour un même compte.
 */
@Service
public class FleetService {

    private static final int TAILLE_MAX = 200;

    /**
     * Liste FERMÉE des types de véhicule. Le type étant une colonne texte libre,
     * un invariant du genre « permis obligatoire SI type == VOITURE » échoue ouvert
     * sur toute autre valeur (faute de frappe, synonyme, lookalike Unicode) : un
     * conducteur sans permis passe. On canonise donc (trim + majuscules) et on
     * REJETTE (400) toute valeur hors liste à l'écriture, côté admin ET partenaire.
     * Seules ces quatre valeurs peuvent être stockées : l'invariant VOITURE devient
     * fiable (fail-closed). Le frontend n'envoie déjà que ces quatre types.
     */
    static final Set<String> TYPES_VEHICULE = Set.of("VELO", "MOTO", "VOITURE", "CAMIONNETTE");

    private final LivreurRepository livreurs;
    private final VehiculeRepository vehicules;

    public FleetService(LivreurRepository livreurs, VehiculeRepository vehicules) {
        this.livreurs = livreurs;
        this.vehicules = vehicules;
    }

    // ------------------------------------------------------------------
    // Livreurs
    // ------------------------------------------------------------------

    /**
     * La flotte, paginée, avec FILTRES facultatifs (tout vide = tous) : par nom,
     * prénom, téléphone (sous-chaînes), et par état ({@code actif} / {@code banni}
     * quand fournis). Les livreurs anonymisés (RGPD) sont exclus.
     */
    public Flux<LivreurDetail> listerLivreurs(String q, Boolean actif, Boolean banni,
                                              int page, int taille) {
        int limit = borneTaille(taille);
        int offset = Math.max(0, page) * limit;
        return livreurs.rechercher(vide(q), actif, banni, limit, offset)
                .map(FleetService::versLivreurDetail);
    }

    public Mono<LivreurDetail> voirLivreur(UUID id) {
        return livreurs.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(FleetService::versLivreurDetail);
    }

    /**
     * Enregistre un livreur en rattachant un compte auth. 409 si déjà rattaché.
     *
     * <p>{@code statutInitial} dit si le livreur démarre VALIDÉ (création ADMIN,
     * l'admin est l'autorité de validation) ou EN_ATTENTE (acceptation d'une
     * invitation PARTENAIRE : l'admin devra valider les pièces avant qu'il roule).
     */
    @Transactional
    public Mono<LivreurDetail> creerLivreur(LivreurCreate req, StatutValidation statutInitial) {
        String sub = (req.authUserId() == null || req.authUserId().isBlank())
                ? null
                : req.authUserId().trim();
        // Compte facultatif : pas de contrôle d'unicité s'il n'y en a pas.
        Mono<Boolean> dejaRattache = sub == null ? Mono.just(false) : livreurs.existsByAuthUserId(sub);
        return validerPermis(req.vehiculeId(), req.permis())
                .then(validerVehiculeLibre(req.vehiculeId(), null))
                .then(dejaRattache)
                .flatMap(existe -> Boolean.TRUE.equals(existe)
                        ? Mono.<Livreur>error(RefusExplique.conflit("Ce compte est déjà un livreur"))
                        : Mono.defer(() -> {
                            Livreur l = new Livreur();
                            l.setAuthUserId(sub);
                            l.setNom(req.nom());
                            l.setPrenom(req.prenom());
                            l.setTelephone(req.telephone());
                            l.setEmail(req.email());
                            l.setPieceIdentite(req.pieceIdentite());
                            l.setPieceIdentiteRef(req.pieceIdentiteRef());
                            l.setPhotoProfil(req.photoProfil());
                            l.setPermis(req.permis());
                            l.setPermisRef(req.permisRef());
                            l.setActif(true);
                            l.setBanni(false);
                            l.setTypePrestation(req.typePrestation());
                            l.setPartenaireId(req.partenaireId());
                            l.setZoneBaseId(req.zoneBaseId());
                            l.setBoutiqueId(req.boutiqueId());
                            l.setCapaciteMax(req.capaciteMax());
                            l.setChargeCourante(0);
                            l.setVehiculeId(req.vehiculeId());
                            l.setStatutValidation(statutInitial);
                            l.preparerAvantEcriture();
                            return livreurs.save(l);
                        }))
                // Course concurrente : l'index unique tranche la seconde insertion.
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(RefusExplique.conflit("Ce compte est déjà un livreur")))
                .map(FleetService::versLivreurDetail);
    }

    /**
     * Le permis est OBLIGATOIRE si le véhicule affecté est une voiture ; facultatif
     * sinon. Contrôle croisé : on lit le type du véhicule affecté. Véhicule non
     * affecté ou introuvable → aucune exigence (l'affectation elle-même est libre).
     */
    /**
     * Canonise un type de véhicule et le valide contre la liste fermée
     * {@link #TYPES_VEHICULE}. Rejette (400) toute valeur inconnue : c'est ce
     * rejet qui ferme le différentiel de l'invariant permis↔voiture (plus de
     * type hors liste traité comme exempt). Rend la valeur canonique à stocker.
     */
    static String canoniserType(String type) {
        String c = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
        if (!TYPES_VEHICULE.contains(c)) {
            throw RefusExplique.demandeInvalide("Type de véhicule inconnu");
        }
        return c;
    }

    Mono<Void> validerPermis(UUID vehiculeId, String permis) {
        boolean aPermis = permis != null && !permis.isBlank();
        if (vehiculeId == null || aPermis) {
            return Mono.empty();
        }
        return vehicules.findById(vehiculeId)
                .flatMap(v -> {
                    // FAIL-CLOSED sur la donnée stockée : à ce point le livreur n'a PAS
                    // de permis (court-circuit plus haut). On exige un permis non
                    // seulement pour une VOITURE explicite, mais aussi pour tout type
                    // non reconnu (donnée héritée, sentinel 'INCONNU' posé par V19) :
                    // un type inconnu pourrait être une voiture. Seuls les types connus
                    // NON-voiture (VELO/MOTO/CAMIONNETTE) dispensent du permis.
                    String ty = v.getType() == null ? "" : v.getType().trim().toUpperCase(Locale.ROOT);
                    boolean exigePermis = "VOITURE".equals(ty) || !TYPES_VEHICULE.contains(ty);
                    return exigePermis
                            ? Mono.<Void>error(RefusExplique.conflit(
                                    "Le permis est obligatoire pour un livreur affecté à une voiture"))
                            : Mono.<Void>empty();
                })
                .then();
    }

    /**
     * Invariant permis↔voiture côté VÉHICULE — le miroir de {@link #validerPermis}
     * (qui, lui, garde le chemin d'affectation DU LIVREUR). Quand un véhicule est
     * ou DEVIENT une voiture, aucun livreur qui le conduit ne doit être sans permis.
     *
     * <p>On couvre les DEUX liens : le livreur rattaché au véhicule côté véhicule
     * ({@code vehicule.livreur_id} = {@code livreurLie}), ET les livreurs qui
     * pointent ce véhicule côté livreur ({@code livreur.vehicule_id}). Sans ce
     * contrôle, on contournait {@code validerPermis} en changeant le TYPE du
     * véhicule (ou en y rattachant un livreur) après coup — un conducteur sans
     * permis se retrouvait sur une voiture. 409 si l'un d'eux n'a pas de permis.
     *
     * <p>{@code vehiculeId} nul (création : le véhicule n'existe pas encore, aucun
     * livreur ne peut le pointer) → on ne vérifie que le livreur explicitement lié.
     */
    Mono<Void> exigerPermisSiVoiture(String type, UUID vehiculeId, UUID livreurLie) {
        // Normalisation (trim) : « voiture » suivi d'une espace ne doit pas échapper
        // à la règle. equalsIgnoreCase gère la casse, trim gère les espaces parasites.
        if (type == null || !"VOITURE".equalsIgnoreCase(type.trim())) {
            return Mono.empty();
        }
        Mono<Void> lie = livreurLie == null
                ? Mono.empty()
                : livreurs.findById(livreurLie)
                        .flatMap(l -> (l.getPermis() != null && !l.getPermis().isBlank())
                                ? Mono.<Void>empty()
                                : Mono.<Void>error(RefusExplique.conflit(
                                        "Le permis est obligatoire pour un livreur affecté à une voiture")));
        Mono<Void> conducteurs = vehiculeId == null
                ? Mono.empty()
                : livreurs.comptageConducteursSansPermis(vehiculeId)
                        .flatMap(n -> n > 0
                                ? Mono.<Void>error(RefusExplique.conflit(
                                        "Le permis est obligatoire pour un livreur affecté à une voiture"))
                                : Mono.<Void>empty());
        return lie.then(conducteurs);
    }

    /**
     * UN VÉHICULE → UN SEUL LIVREUR. Avant d'affecter {@code vehiculeId} à un
     * livreur, on refuse (409) s'il est déjà tenu par un AUTRE livreur. À la
     * création {@code exclureLivreurId} est nul ; à la modification il vaut l'id du
     * livreur édité (qui peut garder son propre véhicule). Pas de véhicule = rien à
     * vérifier. Le contrôle croise {@link LivreurRepository#comptageAutresLivreursSurVehicule}.
     */
    Mono<Void> validerVehiculeLibre(UUID vehiculeId, UUID exclureLivreurId) {
        if (vehiculeId == null) {
            return Mono.empty();
        }
        return livreurs.comptageAutresLivreursSurVehicule(vehiculeId, exclureLivreurId)
                .flatMap(n -> n > 0
                        ? Mono.<Void>error(RefusExplique.conflit(
                                "Ce véhicule est déjà affecté à un autre livreur"))
                        : Mono.empty());
    }

    /**
     * Modifie un livreur par une écriture ciblée. Ne touche NI au compte, NI à la
     * charge (gérée par le dispatch). Refuse (409) un livreur dont l'identité a été
     * effacée (RGPD) — l'UPDATE est gardé sur {@code anonymise_le IS NULL}.
     */
    @Transactional
    public Mono<LivreurDetail> modifierLivreur(UUID id, LivreurUpdate req) {
        return validerPermis(req.vehiculeId(), req.permis())
                .then(validerVehiculeLibre(req.vehiculeId(), id))
                .then(livreurs.majExploitation(id, req.nom(), req.prenom(), req.telephone(),
                        req.email(), req.pieceIdentite(), req.pieceIdentiteRef(), req.photoProfil(),
                        req.permis(), req.permisRef(),
                        req.typePrestation().name(), req.partenaireId(), req.zoneBaseId(),
                        req.boutiqueId(), req.capaciteMax(), req.vehiculeId()))
                .flatMap(lignes -> lignes > 0 ? voirLivreur(id) : refusEcritureLivreur(id));
    }

    /** Bannit un livreur (plus fort qu'une désactivation ; hors dispatch, marqué). */
    @Transactional
    public Mono<LivreurDetail> bannirLivreur(UUID id) {
        return livreurs.bannir(id)
                .flatMap(lignes -> lignes > 0 ? voirLivreur(id) : refusEcritureLivreur(id));
    }

    /**
     * Supprime un livreur — SEULEMENT s'il n'est référencé par rien. Rattaché à des
     * missions ({@code delivery.livreur_id}) ou à un véhicule ({@code vehicule.livreur_id},
     * clé étrangère), on REFUSE (409) et on oriente vers désactiver / bannir. Un
     * livreur créé par erreur et jamais engagé, lui, part.
     */
    @Transactional
    public Mono<Void> supprimerLivreur(UUID id) {
        return livreurs.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(l -> livreurs.comptageMissionsLivreur(id))
                .flatMap(n -> n > 0
                        ? Mono.<Void>error(RefusExplique.conflit(
                                "Ce livreur est rattaché à des missions : désactivez-le ou bannissez-le "
                                        + "plutôt que de le supprimer"))
                        : livreurs.deleteById(id))
                // Clé étrangère vehicule.livreur_id : un véhicule le référence encore.
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(RefusExplique.conflit(
                                "Ce livreur est rattaché à un véhicule ou à des missions : désactivez-le "
                                        + "ou bannissez-le plutôt que de le supprimer")));
    }

    /**
     * Active ou désactive un livreur (un inactif n'est plus candidat au dispatch).
     * Un compte effacé ne se réactive pas : l'UPDATE est gardé sur
     * {@code anonymise_le IS NULL}.
     */
    @Transactional
    public Mono<LivreurDetail> definirActifLivreur(UUID id, boolean actif) {
        return livreurs.definirActif(id, actif)
                .flatMap(lignes -> lignes > 0 ? voirLivreur(id) : refusEcritureLivreur(id));
    }

    /**
     * Zéro ligne touchée par un UPDATE de livreur : on relit pour distinguer
     * l'introuvable (404) du compte effacé, désormais inerte à l'édition (409).
     * Le cas effacé est rare — l'écriture gardée est le chemin normal ; cette
     * relecture n'arrive que sur son échec.
     */
    private Mono<LivreurDetail> refusEcritureLivreur(UUID id) {
        return livreurs.findById(id)
                .flatMap(l -> Mono.<LivreurDetail>error(
                        RefusExplique.conflit("Ce livreur a été effacé (RGPD) et n'est plus modifiable")))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    // ------------------------------------------------------------------
    // Véhicules
    // ------------------------------------------------------------------

    /**
     * Les véhicules, paginés, avec FILTRES facultatifs (tout vide = tous) : par
     * livreur, par type, par état, par couleur (sous-chaîne) et par plaque
     * (sous-chaîne). {@code page}/{@code taille} bornent la fenêtre.
     */
    public Flux<Vehicule> listerVehicules(UUID livreurId, String etat, String q,
                                          int page, int taille) {
        int limit = borneTaille(taille);
        int offset = Math.max(0, page) * limit;
        return vehicules.rechercher(livreurId, vide(etat), vide(q), limit, offset)
                .map(FleetService::versVehicule);
    }

    public Mono<Vehicule> voirVehicule(UUID id) {
        return vehicules.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(FleetService::versVehicule);
    }

    /**
     * Enregistre un véhicule. Le NUMÉRO de flotte est unique : fourni, il est
     * contrôlé (409 si déjà pris) ; absent (portail partenaire), un numéro unique
     * est généré. L'index unique en base tranche en dernier ressort une course
     * concurrente ({@link DataIntegrityViolationException} → 409). Un véhicule neuf
     * est ACTIF.
     */
    @Transactional
    public Mono<Vehicule> creerVehicule(VehiculeCreate req, StatutValidation statutInitial) {
        return Mono.defer(() -> {
        // Type canonisé et validé (liste fermée) AVANT toute écriture : un type
        // inconnu rend 400 et ne peut pas être stocké. L'erreur synchrone de
        // canoniserType devient un onError grâce au Mono.defer englobant.
        String type = canoniserType(req.type());
        String numero = (req.numero() == null || req.numero().isBlank())
                ? "V-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase()
                : req.numero().trim();
        // Invariant permis↔voiture : une voiture neuve ne peut pas être rattachée à
        // un livreur sans permis (véhicule pas encore créé → pas d'autres conducteurs).
        return exigerPermisSiVoiture(type, null, req.livreurId()).then(Mono.defer(() ->
                vehicules.existsByNumero(numero)
                .flatMap(existe -> Boolean.TRUE.equals(existe)
                        ? Mono.<com.restart.delivery_service.entities.Vehicule>error(
                                RefusExplique.conflit("Ce numéro de véhicule est déjà utilisé"))
                        : Mono.defer(() -> {
                            com.restart.delivery_service.entities.Vehicule v =
                                    new com.restart.delivery_service.entities.Vehicule();
                            v.setNumero(numero);
                            v.setType(type);
                            v.setImmatriculation(req.immatriculation());
                            v.setCapacitePoidsGrammes(req.capacitePoidsGrammes());
                            v.setCouleur(req.couleur());
                            v.setPhotoRef(req.photoRef());
                            v.setCarteGrise(req.carteGrise());
                            v.setCarteGriseRef(req.carteGriseRef());
                            v.setVignette(req.vignette());
                            v.setVignetteRef(req.vignetteRef());
                            v.setStationnement(req.stationnement());
                            v.setStationnementRef(req.stationnementRef());
                            v.setLivreurId(req.livreurId());
                            v.setPartenaireId(req.partenaireId());
                            v.setActif(true);
                            v.setEtat(EtatVehicule.ACTIF);
                            v.setStatutValidation(statutInitial);
                            v.preparerAvantEcriture();
                            return vehicules.save(v);
                        }))
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(RefusExplique.conflit("Ce numéro de véhicule est déjà utilisé")))
                .map(FleetService::versVehicule)));
        });
    }

    @Transactional
    public Mono<Vehicule> modifierVehicule(UUID id, VehiculeUpdate req) {
        return Mono.defer(() -> {
        // Type canonisé et validé (liste fermée) : un type inconnu rend 400.
        String type = canoniserType(req.type());
        // Invariant permis↔voiture : si le véhicule est (ou devient) une voiture, le
        // livreur rattaché ET tout conducteur déjà sur ce véhicule doivent avoir un permis.
        return exigerPermisSiVoiture(type, id, req.livreurId()).then(Mono.defer(() ->
                vehicules.majExploitation(id, req.numero(), type, req.immatriculation(),
                        req.capacitePoidsGrammes(), req.couleur(), req.photoRef(),
                        req.carteGrise(), req.carteGriseRef(), req.vignette(), req.vignetteRef(),
                        req.stationnement(), req.stationnementRef(), req.livreurId())
                .flatMap(lignes -> lignes > 0
                        ? voirVehicule(id)
                        : Mono.error(DeliveryException.introuvable()))
                // Numéro repris par un autre véhicule : l'index unique le refuse.
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(RefusExplique.conflit("Ce numéro de véhicule est déjà utilisé")))));
        });
    }

    @Transactional
    public Mono<Vehicule> definirActifVehicule(UUID id, boolean actif) {
        return vehicules.definirActif(id, actif)
                .flatMap(lignes -> lignes > 0
                        ? voirVehicule(id)
                        : Mono.error(DeliveryException.introuvable()));
    }

    /** Signale une PANNE : le véhicule sort du dispatch (réparer = réactiver). */
    @Transactional
    public Mono<Vehicule> signalerPanneVehicule(UUID id) {
        return vehicules.definirEtat(id, EtatVehicule.PANNE.name(), false)
                .flatMap(lignes -> lignes > 0
                        ? voirVehicule(id)
                        : Mono.error(DeliveryException.introuvable()));
    }

    /**
     * Supprime un véhicule — mais SEULEMENT s'il n'est référencé par rien. Un
     * véhicule rattaché à des missions ({@code delivery.vehicule_id}) ou à un
     * livreur casserait des références et de l'historique : on REFUSE (409) et on
     * oriente vers « désactiver » ou « panne ». Un véhicule créé par erreur et
     * jamais utilisé, lui, part — et son numéro de flotte redevient disponible.
     */
    @Transactional
    public Mono<Void> supprimerVehicule(UUID id) {
        return vehicules.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(v -> Mono.zip(vehicules.comptageMissions(id), vehicules.comptageLivreurs(id)))
                .flatMap(compte -> (compte.getT1() > 0 || compte.getT2() > 0)
                        ? Mono.<Void>error(RefusExplique.conflit(
                                "Ce véhicule est rattaché à des missions ou à un livreur : "
                                        + "désactivez-le ou mettez-le en panne plutôt que de le supprimer"))
                        : vehicules.deleteById(id));
    }

    // ------------------------------------------------------------------
    // Utilitaires & projections
    // ------------------------------------------------------------------

    private static int borneTaille(int taille) {
        return Math.max(1, Math.min(TAILLE_MAX, taille));
    }

    /** Normalise un filtre texte : vide/blanc → nul (le filtre ne s'applique pas). */
    private static String vide(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    static LivreurDetail versLivreurDetail(Livreur l) {
        return new LivreurDetail(
                l.getId(), l.getAuthUserId(), l.getNom(), l.getPrenom(), l.getTelephone(),
                l.getEmail(), l.getPieceIdentite(), l.getPieceIdentiteRef(), l.getPhotoProfil(),
                l.getPermis(), l.getPermisRef(),
                !Boolean.FALSE.equals(l.getActif()),
                Boolean.TRUE.equals(l.getBanni()),
                l.getTypePrestation() == null ? null : l.getTypePrestation().name(),
                l.getPartenaireId(), l.getZoneBaseId(), l.getBoutiqueId(), l.getCapaciteMax(),
                l.getChargeCourante() == null ? 0 : l.getChargeCourante(),
                l.getVehiculeId(),
                l.getStatutValidation() == null ? null : l.getStatutValidation().name(),
                l.getMotifRejet(),
                l.getCreatedAt(), l.getUpdatedAt());
    }

    static Vehicule versVehicule(com.restart.delivery_service.entities.Vehicule v) {
        return new Vehicule(
                v.getId(), v.getLivreurId(), v.getPartenaireId(), v.getNumero(), v.getType(),
                v.getImmatriculation(), v.getCapacitePoidsGrammes(),
                v.getCouleur(), v.getPhotoRef(), v.getCarteGrise(), v.getCarteGriseRef(),
                v.getVignette(), v.getVignetteRef(), v.getStationnement(), v.getStationnementRef(),
                !Boolean.FALSE.equals(v.getActif()),
                v.getEtat() == null ? null : v.getEtat().name(),
                v.getStatutValidation() == null ? null : v.getStatutValidation().name(),
                v.getMotifRejet(),
                v.getCreatedAt(), v.getUpdatedAt());
    }
}
