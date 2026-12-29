package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Penalite;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface PenaliteRepository extends ReactiveCrudRepository<Penalite, UUID> {

    /** Les pénalités d'un partenaire (admin + portail), plus récentes d'abord. */
    Flux<Penalite> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId, Pageable pageable);

    /**
     * Somme des pénalités EMISES d'un partenaire (unités entières). {@code 0} si
     * aucune — {@code COALESCE} garantit une valeur. Sert la déduction agrégée du
     * net à régler : on ne réécrit jamais les lignes de règlement immuables.
     */
    @Query("""
            SELECT COALESCE(SUM(montant), 0) FROM penalite
             WHERE partenaire_id = :partenaireId
               AND statut = 'EMISE'
            """)
    Mono<Long> sommeEmisesDuPartenaire(UUID partenaireId);

    /**
     * Annule une pénalité EMISE (émise par erreur) : passage à {@code ANNULEE} en
     * une écriture ciblée, gardée sur {@code statut = 'EMISE'} (on n'annule pas
     * deux fois). {@code @Query} explicite car {@code statut} est un enum (R2DBC
     * ne sait pas encoder l'enum dans une requête dérivée).
     *
     * @return le nombre de lignes modifiées (0 = introuvable / déjà annulée).
     */
    @Modifying
    @Query("""
            UPDATE penalite
               SET statut = 'ANNULEE',
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND statut = 'EMISE'
            """)
    Mono<Integer> annuler(UUID id);
}
