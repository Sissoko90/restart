package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.EvaluationRequest;
import com.restart.delivery_service.dto.response.AgregatEvaluations;
import com.restart.delivery_service.dto.response.EvaluationResponses.AvisLivreur;
import com.restart.delivery_service.dto.response.EvaluationResponses.EvaluationResponse;
import com.restart.delivery_service.dto.response.EvaluationResponses.ResumeEvaluations;
import com.restart.delivery_service.entities.EvaluationLivreur;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.exception.RefusExplique;
import com.restart.delivery_service.repository.EvaluationLivreurRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/**
 * La notation des livreurs par les clients, et son bilan par livreur.
 *
 * <h2>Qui peut noter, et quand</h2>
 *
 * Seul l'ACHETEUR de la course peut la noter ({@code auth_user_id} de la
 * livraison = sujet du jeton), et seulement une fois la course TERMINÉE
 * ({@code LIVREE} ou {@code CLOTUREE}) — on note un service rendu, pas une course
 * en cours. Une course par note (unicité {@code delivery_id}) : la seconde
 * tentative est un conflit, jamais un doublon qui fausserait la moyenne.
 *
 * <h2>IDOR</h2>
 *
 * Une livraison qui n'est pas celle de l'appelant est rendue INTROUVABLE (404) —
 * on ne confirme pas l'existence d'une course d'autrui.
 */
@Service
public class EvaluationService {

    private static final int AVIS_MAX = 20;

    private final LivraisonRepository livraisons;
    private final EvaluationLivreurRepository evaluations;

    public EvaluationService(LivraisonRepository livraisons,
                             EvaluationLivreurRepository evaluations) {
        this.livraisons = livraisons;
        this.evaluations = evaluations;
    }

    /** Le client note le livreur de SA course terminée. 400/404/409 sinon. */
    @Transactional
    public Mono<EvaluationResponse> evaluer(UUID deliveryId, String client, EvaluationRequest req) {
        return livraisonDuClient(deliveryId, client)
                .flatMap(mission -> {
                    if (mission.getStatut() != StatutLivraison.LIVREE
                            && mission.getStatut() != StatutLivraison.CLOTUREE) {
                        return Mono.error(RefusExplique.demandeInvalide(
                                "La livraison n'est pas encore terminée : on ne note qu'une course reçue."));
                    }
                    if (mission.getLivreurId() == null) {
                        return Mono.error(RefusExplique.demandeInvalide(
                                "Aucun livreur n'est rattaché à cette livraison."));
                    }
                    return evaluations.existsByDeliveryId(deliveryId).flatMap(dejaNote ->
                            Boolean.TRUE.equals(dejaNote)
                                    ? Mono.<EvaluationResponse>error(RefusExplique.conflit(
                                            "Vous avez déjà noté cette livraison."))
                                    : enregistrer(mission, client, req));
                });
    }

    private Mono<EvaluationResponse> enregistrer(Livraison mission, String client, EvaluationRequest req) {
        EvaluationLivreur e = new EvaluationLivreur();
        e.setDeliveryId(mission.getId());
        e.setLivreurId(mission.getLivreurId());
        e.setAuthUserId(client);
        e.setNoteProprete(req.proprete());
        e.setNoteSatisfaction(req.satisfaction());
        e.setNoteDelai(req.delai());
        e.setNoteHabillement(req.habillement());
        e.setNoteGlobale(moyenneDes(req));
        e.setCommentaire(req.commentaire() == null || req.commentaire().isBlank()
                ? null : req.commentaire().trim());
        e.preparerAvantEcriture();
        return evaluations.save(e)
                // Course concurrente : l'unicité delivery_id tranche la 2ᵉ insertion.
                .onErrorResume(DataIntegrityViolationException.class, ex ->
                        Mono.error(RefusExplique.conflit("Vous avez déjà noté cette livraison.")))
                .map(EvaluationService::versReponse);
    }

    /** L'évaluation que l'appelant a (ou n'a pas encore) posée sur SA course. */
    public Mono<EvaluationResponse> monEvaluation(UUID deliveryId, String client) {
        return livraisonDuClient(deliveryId, client)
                .flatMap(mission -> evaluations.findByDeliveryId(deliveryId))
                .map(EvaluationService::versReponse);
    }

    /** Le bilan d'un livreur : moyennes par critère + globale, et avis récents. */
    public Mono<ResumeEvaluations> resume(UUID livreurId) {
        return Mono.zip(
                evaluations.agreger(livreurId),
                evaluations.avisRecents(livreurId, AVIS_MAX).collectList())
                .map(tuple -> {
                    AgregatEvaluations a = tuple.getT1();
                    long nombre = a.nombre() == null ? 0 : a.nombre();
                    List<AvisLivreur> avis = tuple.getT2().stream()
                            .map(e -> new AvisLivreur(e.getNoteGlobale(), e.getCommentaire(), e.getCreatedAt()))
                            .toList();
                    return new ResumeEvaluations(
                            nombre,
                            arrondir(a.globale()),
                            arrondir(a.proprete()),
                            arrondir(a.satisfaction()),
                            arrondir(a.delai()),
                            arrondir(a.habillement()),
                            avis);
                });
    }

    // ------------------------------------------------------------------

    /** La livraison de l'appelant, ou INTROUVABLE (404) si elle ne lui appartient pas. */
    private Mono<Livraison> livraisonDuClient(UUID deliveryId, String client) {
        return livraisons.findById(deliveryId)
                .filter(mission -> client != null && client.equals(mission.getAuthUserId()))
                .switchIfEmpty(Mono.error(RefusExplique.introuvable("Livraison introuvable.")));
    }

    private static BigDecimal moyenneDes(EvaluationRequest req) {
        int somme = req.proprete() + req.satisfaction() + req.delai() + req.habillement();
        return BigDecimal.valueOf(somme)
                .divide(BigDecimal.valueOf(4), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal arrondir(Double d) {
        return d == null ? null : BigDecimal.valueOf(d).setScale(2, RoundingMode.HALF_UP);
    }

    private static EvaluationResponse versReponse(EvaluationLivreur e) {
        return new EvaluationResponse(
                e.getDeliveryId(), e.getLivreurId(), e.getNoteProprete(), e.getNoteSatisfaction(),
                e.getNoteDelai(), e.getNoteHabillement(), e.getNoteGlobale(), e.getCommentaire(),
                e.getCreatedAt());
    }
}
