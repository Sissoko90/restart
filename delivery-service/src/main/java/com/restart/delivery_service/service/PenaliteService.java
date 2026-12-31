package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.PenaliteRequests.EmettrePenalite;
import com.restart.delivery_service.dto.response.PenaliteResponse;
import com.restart.delivery_service.entities.Penalite;
import com.restart.delivery_service.enums.MotifPenalite;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.enums.StatutPenalite;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.exception.RefusExplique;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.PenaliteRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Les pénalités partenaires : émission par l'admin, consultation par l'admin et
 * par le partenaire, annulation par l'admin.
 *
 * <h2>Émise par l'admin, vue par le partenaire</h2>
 *
 * L'admin inflige une pénalité à un partenaire APPROUVÉ (et non effacé) pour un
 * manquement aux conditions de service. Le partenaire ne voit QUE les siennes
 * (résolues par {@code authUserId}, jamais par un identifiant du corps). Une
 * pénalité émise par erreur s'annule (UPDATE gardé), elle ne se réécrit pas.
 *
 * <h2>Effet financier : déduction agrégée</h2>
 *
 * Une pénalité {@code EMISE} diminue le net à régler du partenaire, calculé par
 * {@link PartenaireDashboardService} comme « somme des règlements à régler − somme
 * des pénalités émises ». On NE touche PAS aux lignes de règlement immuables.
 */
@Service
public class PenaliteService {

    private static final int TAILLE_MAX = 200;

    private final PenaliteRepository penalites;
    private final PartenaireRepository partenaires;

    public PenaliteService(PenaliteRepository penalites, PartenaireRepository partenaires) {
        this.penalites = penalites;
        this.partenaires = partenaires;
    }

    // ------------------------------------------------------------------
    // Admin
    // ------------------------------------------------------------------

    /**
     * Émet une pénalité contre un partenaire APPROUVÉ. 400 si le motif est inconnu,
     * 404 si le partenaire n'existe pas, 409 s'il est effacé (RGPD) ou pas encore
     * approuvé.
     */
    @Transactional
    public Mono<PenaliteResponse> emettre(UUID partenaireId, EmettrePenalite req, String admin) {
        MotifPenalite motif = parseMotif(req.motif());
        return partenaires.findById(partenaireId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(p -> {
                    if (p.getAnonymiseLe() != null) {
                        return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Ce compte a été effacé (RGPD)"));
                    }
                    if (p.getStatut() != StatutPartenaire.APPROUVE) {
                        return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Seul un partenaire approuvé peut recevoir une pénalité"));
                    }
                    Penalite pen = new Penalite();
                    pen.setPartenaireId(partenaireId);
                    pen.setLivraisonId(req.livraisonId());
                    pen.setMotif(motif);
                    pen.setMontant(req.montant());
                    pen.setDevise(req.devise() == null || req.devise().isBlank() ? "XOF" : req.devise());
                    pen.setStatut(StatutPenalite.EMISE);
                    pen.setNote(req.note());
                    pen.setEmisePar(admin);
                    pen.preparerAvantEcriture();
                    return penalites.save(pen);
                })
                .map(PenaliteService::versReponse);
    }

    /** Les pénalités d'un partenaire (admin), plus récentes d'abord, paginées. */
    public Flux<PenaliteResponse> lister(UUID partenaireId, int page, int taille) {
        return penalites.findByPartenaireIdOrderByCreatedAtDesc(partenaireId, pageable(page, taille))
                .map(PenaliteService::versReponse);
    }

    /**
     * Annule une pénalité EMISE. L'écriture gardée ({@code statut = 'EMISE'})
     * tranche la course ; 0 ligne → 409 si elle existe (déjà annulée), 404 sinon.
     */
    @Transactional
    public Mono<PenaliteResponse> annuler(UUID penaliteId, String admin) {
        return penalites.annuler(penaliteId, admin)
                .flatMap(lignes -> lignes > 0
                        ? penalites.findById(penaliteId).map(PenaliteService::versReponse)
                        : penalites.findById(penaliteId)
                                .flatMap(p -> Mono.<PenaliteResponse>error(new RefusExplique(
                                        HttpStatus.CONFLICT, "Cette pénalité est déjà annulée")))
                                .switchIfEmpty(Mono.error(DeliveryException.introuvable())));
    }

    // ------------------------------------------------------------------
    // Partenaire (portail)
    // ------------------------------------------------------------------

    /**
     * Mes pénalités (portail). Résolues par {@code authUserId} : un partenaire ne
     * voit que les siennes. Lisibles même suspendu (il doit pouvoir constater ce
     * qui lui est imputé), mais pas sur un dossier non approuvé / effacé → 404.
     */
    public Flux<PenaliteResponse> mesPenalites(String sub, int page, int taille) {
        return partenaires.findByAuthUserId(sub)
                .filter(p -> p.getStatut() == StatutPartenaire.APPROUVE && p.getAnonymiseLe() == null)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMapMany(p -> penalites.findByPartenaireIdOrderByCreatedAtDesc(
                        p.getId(), pageable(page, taille)))
                // Vue partenaire : l'identité de l'admin qui a décidé (emisePar) ne
                // lui est PAS révélée — il voit la sanction, pas son auteur interne.
                .map(PenaliteService::versReponseMasquee);
    }

    // ------------------------------------------------------------------
    // Utilitaires
    // ------------------------------------------------------------------

    private static PageRequest pageable(int page, int taille) {
        return PageRequest.of(Math.max(0, page), Math.max(1, Math.min(TAILLE_MAX, taille)));
    }

    private static MotifPenalite parseMotif(String motif) {
        try {
            return MotifPenalite.valueOf(motif.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw RefusExplique.demandeInvalide("Motif de pénalité inconnu : " + motif);
        }
    }

    private static PenaliteResponse versReponse(Penalite p) {
        return versReponse(p, p.getEmisePar());
    }

    /** Vue partenaire : identité de l'admin décideur ({@code emisePar}) masquée. */
    private static PenaliteResponse versReponseMasquee(Penalite p) {
        return versReponse(p, null);
    }

    private static PenaliteResponse versReponse(Penalite p, String emisePar) {
        return new PenaliteResponse(
                p.getId(), p.getPartenaireId(), p.getLivraisonId(),
                p.getMotif() == null ? null : p.getMotif().name(),
                p.getMontant() == null ? 0L : p.getMontant(),
                p.getDevise(),
                p.getStatut() == null ? null : p.getStatut().name(),
                p.getNote(), emisePar, p.getCreatedAt());
    }
}
