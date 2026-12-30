package com.restart.analytics_service.repository;

import com.restart.analytics_service.entities.FaitAchat;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

@Repository
public interface FaitAchatRepository extends ReactiveCrudRepository<FaitAchat, UUID> {

    /** Les faits d'achat d'un sujet, pour l'export RGPD. */
    Flux<FaitAchat> findBySujetPseudonymeOrderByOccurredAtDesc(String sujetPseudonyme);

    /** Le nombre d'achats depuis une borne, pour la synthese admin. */
    Mono<Long> countByOccurredAtGreaterThanEqual(LocalDateTime depuis);

    /**
     * La somme des frais de livraison depuis une borne, pour la synthese admin.
     * {@code COALESCE} : zero plutot que null quand il n'y a aucun achat.
     */
    @Query("SELECT COALESCE(SUM(frais_livraison), 0) FROM fait_achat WHERE occurred_at >= :depuis")
    Mono<Long> sommeFraisDepuis(LocalDateTime depuis);

    /**
     * Efface tous les faits d'achat d'un sujet (RGPD). {@code @Modifying}
     * obligatoire ([[update-sans-modifying]]).
     *
     * @return le nombre de lignes supprimees.
     */
    @Modifying
    @Query("DELETE FROM fait_achat WHERE sujet_pseudonyme = :sujet")
    Mono<Long> supprimerToutesPour(String sujet);
}
