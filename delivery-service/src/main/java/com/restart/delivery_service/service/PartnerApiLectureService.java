package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.OffreLivreurResponse;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.AffectationRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Les LECTURES de l'API machine-à-machine du partenaire ({@code /partner/**}).
 *
 * <h2>Porté par le partenaire authentifié, IDOR-safe</h2>
 *
 * L'identité ne vient PAS d'un {@code sub} JWT ici mais du principal posé par
 * {@code PartnerApiAuthWebFilter} : son {@code name} EST l'identifiant du
 * partenaire, et sa recevabilité (APPROUVÉ, actif, non anonymisé) a déjà été
 * vérifiée à l'authentification. Toutes les lectures sont donc scellées sur ce
 * {@code partenaireId} : un partenaire ne voit jamais les offres ou missions
 * d'un autre — une mission hors de son périmètre rend 404, jamais 403 (on ne
 * confirme pas son existence).
 *
 * <h2>Deux mailles de visibilité, comme pour le livreur</h2>
 *
 * Les OFFRES sont diffusées à plusieurs candidats : on n'en projette qu'un
 * APERÇU grossier ({@code ApercuMissionResponse}, via {@link OffreLivreurResponse}),
 * SANS la moindre coordonnée de l'acheteur. Les détails précis (destinataire,
 * téléphone, adresse) n'apparaissent QU'APRÈS acceptation, dans les MISSIONS
 * confiées au partenaire — celles qu'il a prises et doit livrer.
 */
@Service
public class PartnerApiLectureService {

    private static final int TAILLE_MAX = 200;

    private final AffectationRepository affectations;
    private final LivraisonRepository livraisons;

    public PartnerApiLectureService(AffectationRepository affectations,
                                    LivraisonRepository livraisons) {
        this.affectations = affectations;
        this.livraisons = livraisons;
    }

    /**
     * Les offres ouvertes diffusées à ce partenaire. Défense en profondeur :
     * seule une mission ENCORE {@code PRETE_RETRAIT} est proposée — une offre dont
     * la mission est déjà partie (acceptée ailleurs, annulée), si le balayage des
     * offres sœurs a raté, n'apparaît pas comme acceptable.
     */
    public Flux<OffreLivreurResponse> offres(UUID partenaireId) {
        return affectations.offresEnCoursDuPartenaire(partenaireId)
                .concatMap(offre -> livraisons.findById(offre.getDeliveryId())
                        .filter(mission -> mission.getStatut() == StatutLivraison.PRETE_RETRAIT)
                        .map(mission -> new OffreLivreurResponse(
                                LivraisonService.versAffectation(offre),
                                LivraisonService.versApercu(mission))));
    }

    /** Les missions confiées à ce partenaire, plus récentes d'abord, paginées. */
    public Flux<LivraisonResponse> missions(UUID partenaireId, int page, int taille) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), borneTaille(taille));
        return livraisons.findByPartenaireIdOrderByCreatedAtDesc(partenaireId, pageable)
                .map(LivraisonService::versLivraison);
    }

    /**
     * Le détail d'UNE mission du partenaire, ou 404 si elle ne lui appartient pas
     * (ou n'existe pas) — même réponse opaque dans les deux cas (IDOR).
     */
    public Mono<LivraisonResponse> mission(UUID partenaireId, UUID missionId) {
        return livraisons.findById(missionId)
                .filter(m -> partenaireId.equals(m.getPartenaireId()))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(LivraisonService::versLivraison);
    }

    private static int borneTaille(int taille) {
        return Math.max(1, Math.min(TAILLE_MAX, taille));
    }
}
