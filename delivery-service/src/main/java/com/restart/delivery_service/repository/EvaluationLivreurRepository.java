package com.restart.delivery_service.repository;

import com.restart.delivery_service.dto.response.AgregatEvaluations;
import com.restart.delivery_service.entities.EvaluationLivreur;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * L'accès aux évaluations de livreurs : une par livraison, lues en bilan par
 * livreur (moyennes + avis récents).
 */
public interface EvaluationLivreurRepository
        extends ReactiveCrudRepository<EvaluationLivreur, UUID> {

    /** Cette livraison a-t-elle déjà été notée ? (unicité métier, double de l'index.) */
    Mono<Boolean> existsByDeliveryId(UUID deliveryId);

    /** L'évaluation d'une livraison, s'il y en a une. */
    Mono<EvaluationLivreur> findByDeliveryId(UUID deliveryId);

    /**
     * Le bilan d'un livreur en UNE requête : nombre d'avis et moyennes par critère.
     * Les {@code AVG} sont nuls quand le livreur n'a aucun avis — la ligne existe
     * tout de même ({@code COUNT} = 0), et le service en fait un résumé « vide ».
     * Les alias correspondent aux composants d'{@link AgregatEvaluations}.
     */
    @Query("""
            SELECT COUNT(*)              AS nombre,
                   AVG(note_globale)     AS globale,
                   AVG(note_proprete)    AS proprete,
                   AVG(note_satisfaction) AS satisfaction,
                   AVG(note_delai)       AS delai,
                   AVG(note_habillement) AS habillement
            FROM evaluation_livreur
            WHERE livreur_id = :livreurId
            """)
    Mono<AgregatEvaluations> agreger(@Param("livreurId") UUID livreurId);

    /** Les avis les plus récents d'un livreur (pour la fiche admin). */
    @Query("""
            SELECT * FROM evaluation_livreur
            WHERE livreur_id = :livreurId
            ORDER BY created_at DESC
            LIMIT :limite
            """)
    Flux<EvaluationLivreur> avisRecents(@Param("livreurId") UUID livreurId, @Param("limite") int limite);

    /**
     * Efface (RGPD art. 17) le COMMENTAIRE libre laissé par un acheteur. C'est de
     * la PII : un texte rédigé par la personne, qui peut la décrire ou nommer des
     * tiers. Les NOTES chiffrées restent (ni nominatives ni réidentifiantes à
     * elles seules) et {@code auth_user_id} reste un jeton opaque une fois
     * l'identité effacée en amont (auth-service). Idempotent.
     *
     * <p>On efface par AUTEUR ({@code auth_user_id} = le sujet). On ne touche PAS
     * aux commentaires À PROPOS d'un livreur effacé : ce sont les données de leurs
     * AUTEURS, pas du livreur — les effacer supprimerait la PII d'autrui.
     *
     * @return le nombre de commentaires effacés.
     */
    @Modifying
    @Query("""
            UPDATE evaluation_livreur
               SET commentaire = NULL,
                   updated_at = CURRENT_TIMESTAMP
             WHERE auth_user_id = :subjectId
            """)
    Mono<Integer> anonymiserCommentairesPour(@Param("subjectId") String subjectId);
}
