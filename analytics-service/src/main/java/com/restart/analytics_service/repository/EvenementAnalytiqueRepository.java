package com.restart.analytics_service.repository;

import com.restart.analytics_service.dto.response.ComptageParType;
import com.restart.analytics_service.entities.EvenementAnalytique;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

@Repository
public interface EvenementAnalytiqueRepository extends ReactiveCrudRepository<EvenementAnalytique, UUID> {

    /**
     * Les evenements depuis une borne, pour l'agregation de popularite. Lecture
     * potentiellement large : l'appelant l'isole sur {@code boundedElastic}.
     */
    Flux<EvenementAnalytique> findByOccurredAtGreaterThanEqual(LocalDateTime depuis);

    /** Le nombre d'evenements depuis une borne, pour la synthese admin. */
    Mono<Long> countByOccurredAtGreaterThanEqual(LocalDateTime depuis);

    /**
     * Le nombre d'evenements PAR TYPE depuis une borne, pour la synthese admin.
     *
     * <p>Agrege en base (GROUP BY) et non en memoire : ramener tous les
     * evenements pour les compter cote service ferait exactement le N+1 que la
     * popularite evite deja. La lecture reste petite (une ligne par type).
     */
    @Query("SELECT type, COUNT(*) AS total FROM evenement_analytique "
            + "WHERE occurred_at >= :depuis GROUP BY type ORDER BY total DESC")
    Flux<ComptageParType> compterParTypeDepuis(LocalDateTime depuis);

    /** Les evenements d'un sujet, pour l'export RGPD (droit d'acces, art. 15). */
    Flux<EvenementAnalytique> findBySujetPseudonymeOrderByOccurredAtDesc(String sujetPseudonyme);

    /**
     * Efface tous les evenements d'un sujet (RGPD). {@code @Modifying} obligatoire :
     * sans lui, l'UPDATE/DELETE derive n'emet rien (le defaut [[update-sans-modifying]]).
     *
     * @return le nombre de lignes supprimees (registre de preuve RGPD).
     */
    @Modifying
    @Query("DELETE FROM evenement_analytique WHERE sujet_pseudonyme = :sujet")
    Mono<Long> supprimerToutesPour(String sujet);
}
