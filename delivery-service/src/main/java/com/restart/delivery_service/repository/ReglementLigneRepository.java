package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.ReglementLigne;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface ReglementLigneRepository extends ReactiveCrudRepository<ReglementLigne, UUID> {

    Flux<ReglementLigne> findByDeliveryId(UUID deliveryId);

    /** Garde-fou d'immutabilité : ne pas re-poser une ligne pour la même mission. */
    Mono<Boolean> existsByDeliveryId(UUID deliveryId);

    /** Les lignes de règlement d'un partenaire (portail), plus récentes d'abord. */
    Flux<ReglementLigne> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId, Pageable pageable);

    /**
     * Nombre de lignes d'un partenaire dans un statut donné (ex. A_REGLER).
     *
     * <p>Requête EXPLICITE (et non dérivée du nom) À DESSEIN : la propriété
     * {@code statut} de l'entité est un enum ({@link com.restart.delivery_service.enums.StatutReglement}).
     * Une requête dérivée convertirait l'argument {@code String} vers ce type enum
     * AVANT de le lier, et R2DBC ne sait pas encoder l'enum (« Cannot encode
     * parameter of type StatutReglement ») → 500. En {@code @Query}, le paramètre
     * nommé est lié tel quel, en {@code String} : le pilote l'encode sans peine.
     */
    @Query("""
            SELECT COUNT(*) FROM reglement_ligne
             WHERE partenaire_id = :partenaireId
               AND statut = :statut
            """)
    Mono<Long> countByPartenaireIdAndStatut(UUID partenaireId, String statut);

    /**
     * Somme du net « à régler » dû à un partenaire (unités mineures). {@code 0} si
     * aucune ligne — {@code COALESCE} garantit une valeur, jamais un vide.
     */
    @Query("""
            SELECT COALESCE(SUM(montant_net), 0) FROM reglement_ligne
             WHERE partenaire_id = :partenaireId
               AND statut = 'A_REGLER'
            """)
    Mono<Long> sommeNetAReglerDuPartenaire(UUID partenaireId);
}
