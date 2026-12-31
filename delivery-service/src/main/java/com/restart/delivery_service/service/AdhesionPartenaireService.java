package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.AdhesionRequests.ConditionsPartenaire;
import com.restart.delivery_service.dto.request.AdhesionRequests.DecisionApprobation;
import com.restart.delivery_service.dto.request.AdhesionRequests.DecisionRefus;
import com.restart.delivery_service.dto.request.AdhesionRequests.DemandeAdhesion;
import com.restart.delivery_service.client.ClientMarket;
import com.restart.delivery_service.client.ClientMedia;
import com.restart.delivery_service.dto.response.PartenaireResponses.MonAdhesion;
import com.restart.delivery_service.dto.response.PartenaireResponses.PartenaireDetail;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.exception.RefusExplique;
import com.restart.delivery_service.repository.PartenaireRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * L'adhésion d'un partenaire de livraison : le dépôt par le demandeur, la décision
 * par l'administrateur.
 *
 * <h2>Une demande EST le partenaire</h2>
 *
 * Un compte connecté dépose une demande ; elle naît partenaire {@code EN_ATTENTE}
 * et {@code actif = FALSE} (donc hors dispatch). L'admin approuve — le partenaire
 * devient {@code APPROUVE} et actif, avec ses conditions commerciales — ou refuse,
 * avec un motif rendu au demandeur. Un compte ne porte qu'UNE adhésion (garde par
 * {@code existsByAuthUserId} + index unique : une course concurrente est tranchée
 * par la base).
 *
 * <h2>Écritures ciblées et gardées</h2>
 *
 * Décision et édition passent par des UPDATE conditionnels (jamais de
 * read-modify-save) : la transition d'adhésion est gardée dans le {@code WHERE}
 * ({@code statut = 'EN_ATTENTE'}), et toute écriture est refusée sur un compte
 * effacé ({@code anonymise_le IS NULL}). Même discipline que la flotte.
 */
@Service
public class AdhesionPartenaireService {

    private static final int TAILLE_MAX = 200;

    /**
     * Version courante des conditions du partenariat. DOIT rester STRICTEMENT
     * alignée avec le frontend (SanKadi : {@code src/data/conditionsPartenaire.ts}
     * → {@code VERSION_CONDITIONS_PARTENAIRE}). On refuse un dépôt dont la version
     * ne correspond pas : on ne peut pas accepter un texte périmé. Changer le texte
     * ⇒ incrémenter des DEUX côtés ⇒ force une nouvelle acceptation.
     */
    static final String VERSION_CONDITIONS = "2026-12-29";

    private final PartenaireRepository partenaires;
    private final ClientMedia media;
    private final ClientMarket market;

    /**
     * Les codes de pièces exigées d'un partenaire avant approbation (RCCM, NIF par
     * défaut). Configurable : la POLITIQUE vit ici, media n'est que le coffre. Une
     * liste vide désactive le contrôle (aucune pièce exigée).
     */
    private final List<String> piecesObligatoires;

    public AdhesionPartenaireService(
            PartenaireRepository partenaires,
            ClientMedia media,
            ClientMarket market,
            @Value("${delivery.partenaire.pieces-obligatoires:RCCM,NIF}") String piecesCsv) {
        this.partenaires = partenaires;
        this.media = media;
        this.market = market;
        this.piecesObligatoires = (piecesCsv == null || piecesCsv.isBlank())
                ? List.of()
                : Arrays.stream(piecesCsv.split(",")).map(String::trim)
                        .filter(s -> !s.isEmpty()).toList();
    }

    // ------------------------------------------------------------------
    // Demandeur
    // ------------------------------------------------------------------

    /**
     * Dépose une demande d'adhésion. 409 si le compte a déjà une adhésion, OU s'il
     * tient une boutique (règle bidirectionnelle : un compte boutique ne crée pas
     * d'espace logistique — l'inverse est gardé par market à l'ouverture d'une
     * boutique). L'unicité (local) est vérifiée d'abord ; la boutique (appel à
     * market) seulement si le compte est libre, pour ne pas appeler market quand on
     * refuse déjà. market injoignable → 503 (fail-closed, cf. {@link ClientMarket}).
     */
    @Transactional
    public Mono<MonAdhesion> deposerDemande(String sub, DemandeAdhesion req) {
        // Consentement forcé : on n'ouvre pas de dossier sans acceptation de la
        // version COURANTE des conditions (version périmée ou absente = refus).
        if (!VERSION_CONDITIONS.equals(req.conditionsVersion())) {
            return Mono.error(new RefusExplique(HttpStatus.BAD_REQUEST,
                    "Vous devez lire et accepter la version courante des conditions du partenariat"));
        }
        return partenaires.existsByAuthUserId(sub)
                .flatMap(existe -> Boolean.TRUE.equals(existe)
                        ? Mono.<Partenaire>error(new RefusExplique(HttpStatus.CONFLICT,
                                "Vous avez déjà une demande d'adhésion partenaire"))
                        : market.possedeBoutique(sub).flatMap(aBoutique -> Boolean.TRUE.equals(aBoutique)
                            ? Mono.<Partenaire>error(new RefusExplique(HttpStatus.CONFLICT,
                                "Ce compte tient une boutique. Un compte vendeur ne peut pas "
                                        + "ouvrir d'espace partenaire logistique."))
                            : Mono.defer(() -> {
                            Partenaire p = new Partenaire();
                            p.setAuthUserId(sub);
                            p.setNom(req.nom());
                            p.setContactEmail(req.contactEmail());
                            p.setContactTelephone(req.contactTelephone());
                            p.setZonesCouvertes(req.zonesCouvertes());
                            p.setStatut(StatutPartenaire.EN_ATTENTE);
                            p.setActif(false);
                            // Preuve du consentement (version + horodatage), comme la boutique.
                            p.setConditionsVersion(VERSION_CONDITIONS);
                            p.setConditionsAccepteesLe(java.time.LocalDateTime.now());
                            p.preparerAvantEcriture();
                            return partenaires.save(p);
                        })))
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Vous avez déjà une demande d'adhésion partenaire")))
                .map(AdhesionPartenaireService::versMonAdhesion);
    }

    /**
     * Mon adhésion (demandeur). Mono VIDE si le compte n'a pas de demande — le
     * contrôleur en fait un 204 (absence normale), et non un 404 : c'est une
     * sonde de chargement, pas une ressource qu'on affirme introuvable.
     */
    public Mono<MonAdhesion> monAdhesion(String sub) {
        return partenaires.findByAuthUserId(sub)
                .map(AdhesionPartenaireService::versMonAdhesion);
    }

    // ------------------------------------------------------------------
    // Administrateur
    // ------------------------------------------------------------------

    /** Les adhésions, paginées. {@code statut} filtre la file (ex. EN_ATTENTE). */
    public Flux<PartenaireDetail> lister(String statut, int page, int taille) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), borneTaille(taille));
        Flux<Partenaire> source = (statut == null || statut.isBlank())
                ? partenaires.findAllByOrderByCreatedAtDesc(pageable)
                : partenaires.findByStatutOrderByCreatedAtDesc(parseStatut(statut), pageable);
        return source.map(AdhesionPartenaireService::versDetail);
    }

    public Mono<PartenaireDetail> voir(UUID id) {
        return partenaires.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(AdhesionPartenaireService::versDetail);
    }

    /**
     * Approuve une demande EN ATTENTE : statut APPROUVÉ, actif, conditions posées.
     *
     * <h3>Les pièces obligatoires gardent l'approbation</h3>
     *
     * On lit d'abord la demande (pour l'état et le compte du demandeur), puis on
     * vérifie auprès de media que les pièces exigées ({@link #piecesObligatoires})
     * sont déposées. Incomplet → 409, la liste manquante rendue à l'admin. media
     * injoignable → 503 (fail-closed, voir {@link ClientMedia}) : on n'approuve
     * jamais sans avoir pu vérifier. La complétude acquise, l'écriture passe par
     * l'UPDATE gardé ({@code statut = 'EN_ATTENTE'}), qui tranche aussi la course
     * concurrente.
     */
    @Transactional
    public Mono<PartenaireDetail> approuver(UUID id, DecisionApprobation req, String admin) {
        return partenaires.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(p -> {
                    if (p.getStatut() != StatutPartenaire.EN_ATTENTE) {
                        return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Cette adhésion n'est plus en attente"));
                    }
                    if (p.getAnonymiseLe() != null) {
                        return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Ce compte a été effacé (RGPD)"));
                    }
                    return exigerPasDeBoutique(p.getAuthUserId())
                            .then(verifierPieces(p.getAuthUserId()))
                            .then(Mono.defer(() -> partenaires.approuver(id, req.partRemunerationPourcent(),
                                    req.forfait(), req.zonesCouvertes(), admin)))
                            .flatMap(lignes -> lignes > 0 ? voir(id) : refusDecision(id));
                });
    }

    /**
     * Recontrôle à la transition privilégiée : refuse l'approbation si le compte
     * tient (désormais) une boutique. Ferme la fenêtre TOCTOU — dépôt d'adhésion et
     * ouverture de boutique lancés en parallèle franchissent chacun leur contrôle
     * initial, mais au plus tard l'approbation (ici) et celle de la boutique
     * (ModerationServiceImpl) empêchent les DEUX d'être actifs. market injoignable
     * → 503 (fail-closed).
     */
    private Mono<Void> exigerPasDeBoutique(String authUserId) {
        return market.possedeBoutique(authUserId).flatMap(aBoutique ->
                Boolean.TRUE.equals(aBoutique)
                        ? Mono.<Void>error(new RefusExplique(HttpStatus.CONFLICT,
                                "Ce compte tient une boutique : son adhésion partenaire ne peut "
                                        + "pas être approuvée."))
                        : Mono.empty());
    }

    /** Vérifie les pièces obligatoires du demandeur. Vide si aucune n'est exigée. */
    private Mono<Void> verifierPieces(String authUserId) {
        if (piecesObligatoires.isEmpty() || authUserId == null) {
            return Mono.empty();
        }
        return media.piecesManquantes(authUserId, piecesObligatoires)
                .flatMap(verdict -> verdict.complet()
                        ? Mono.empty()
                        : Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Pièces obligatoires manquantes : " + String.join(", ", verdict.manquantes()))));
    }

    /** Refuse une demande EN ATTENTE avec un motif rendu au demandeur. */
    @Transactional
    public Mono<PartenaireDetail> refuser(UUID id, DecisionRefus req, String admin) {
        return partenaires.refuser(id, req.motif(), admin)
                .flatMap(lignes -> lignes > 0
                        ? voir(id)
                        : refusDecision(id));
    }

    /** Met en pause ou réactive un partenaire APPROUVÉ (disponibilité opérationnelle). */
    @Transactional
    public Mono<PartenaireDetail> definirActif(UUID id, boolean actif) {
        return partenaires.definirActif(id, actif)
                .flatMap(lignes -> lignes > 0
                        ? voir(id)
                        : refusLigne(id, "Seul un partenaire approuvé (et non effacé) peut être mis en pause ou réactivé"));
    }

    /** Édite les conditions d'un partenaire (nom, contact, zones, rémunération). */
    @Transactional
    public Mono<PartenaireDetail> modifierConditions(UUID id, ConditionsPartenaire req) {
        return partenaires.majConditions(id, req.nom(), req.contactEmail(),
                        req.contactTelephone(), req.zonesCouvertes(),
                        req.partRemunerationPourcent(), req.forfait())
                .flatMap(lignes -> lignes > 0
                        ? voir(id)
                        : refusLigne(id, "Ce partenaire a été effacé (RGPD) et n'est plus modifiable"));
    }

    // ------------------------------------------------------------------
    // Utilitaires
    // ------------------------------------------------------------------

    /**
     * Zéro ligne touchée par une DÉCISION : l'adhésion existe mais n'est plus en
     * attente (déjà tranchée) ou le compte est effacé — 409, motif rendu ; sinon
     * elle est introuvable — 404.
     */
    private Mono<PartenaireDetail> refusDecision(UUID id) {
        return refusLigne(id, "Décision impossible : cette adhésion n'est plus en attente (ou le compte a été effacé)");
    }

    /** Zéro ligne : 409 (motif rendu) si la ligne existe, 404 sinon. */
    private Mono<PartenaireDetail> refusLigne(UUID id, String motifSiExiste) {
        return partenaires.findById(id)
                .flatMap(p -> Mono.<PartenaireDetail>error(new RefusExplique(HttpStatus.CONFLICT, motifSiExiste)))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    private static int borneTaille(int taille) {
        return Math.max(1, Math.min(TAILLE_MAX, taille));
    }

    private static StatutPartenaire parseStatut(String statut) {
        try {
            return StatutPartenaire.valueOf(statut.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw RefusExplique.demandeInvalide("Statut inconnu : " + statut);
        }
    }

    private static PartenaireDetail versDetail(Partenaire p) {
        return new PartenaireDetail(
                p.getId(), p.getAuthUserId(), p.getNom(),
                p.getStatut() == null ? null : p.getStatut().name(),
                !Boolean.FALSE.equals(p.getActif()),
                p.getContactEmail(), p.getContactTelephone(), p.getZonesCouvertes(),
                p.getPartRemunerationPourcent(), p.getForfait(), p.getMotifRefus(),
                p.getDecideLe(), p.getDecidePar(),
                p.getConditionsVersion(), p.getConditionsAccepteesLe(),
                p.getCreatedAt(), p.getUpdatedAt());
    }

    private static MonAdhesion versMonAdhesion(Partenaire p) {
        return new MonAdhesion(
                p.getId(), p.getNom(),
                p.getStatut() == null ? null : p.getStatut().name(),
                !Boolean.FALSE.equals(p.getActif()),
                p.getContactEmail(), p.getContactTelephone(), p.getZonesCouvertes(),
                p.getPartRemunerationPourcent(), p.getForfait(), p.getMotifRefus(),
                p.getDecideLe(),
                p.getConditionsVersion(), p.getConditionsAccepteesLe(),
                p.getCreatedAt());
    }
}
