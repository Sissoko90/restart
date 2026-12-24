package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.TraceLivraison;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La piste DURABLE d'une mission : les points conservés en base après la course.
 */
@Repository
public interface TraceLivraisonRepository extends ReactiveCrudRepository<TraceLivraison, UUID> {

    /** Tous les points d'une mission, du plus ancien au plus récent (pour rejouer le trajet). */
    Flux<TraceLivraison> findByDeliveryIdOrderByReleveLeAsc(UUID deliveryId);

    /**
     * Efface (RGPD art. 17) la piste des missions touchant la personne effacée.
     *
     * <h3>Un trajet nomme DEUX personnes, et la ligne n'a rien d'autre à garder</h3>
     *
     * La suite des points révèle où l'ACHETEUR habite (la destination) ET où le
     * LIVREUR est passé. On couvre donc les deux rôles : les missions dont le
     * sujet est l'acheteur ({@code delivery.auth_user_id}) ET celles qu'il a
     * assurées comme livreur ({@code delivery.livreur_id} rattaché à son compte).
     *
     * <p>Ici on SUPPRIME, là où le reste de l'effacement anonymise : une ligne de
     * piste ne porte que des coordonnées et un horodatage — aucune valeur
     * comptable à conserver une fois l'identité retirée, contrairement à la
     * livraison ou au règlement. La livraison elle-même reste (anonymisée) ; sa
     * cascade {@code ON DELETE} ne joue donc pas, d'où cette suppression explicite.
     *
     * @return le nombre de points supprimés, pour le registre de preuve.
     */
    @Modifying
    @Query("""
            DELETE FROM delivery_trace
             WHERE delivery_id IN (
                 SELECT id FROM delivery
                  WHERE auth_user_id = :subjectId
                     OR livreur_id IN (SELECT id FROM livreur WHERE auth_user_id = :subjectId))
            """)
    Mono<Integer> supprimerPour(String subjectId);
}
