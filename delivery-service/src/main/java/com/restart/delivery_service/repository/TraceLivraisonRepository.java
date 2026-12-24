package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.TraceLivraison;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * La piste DURABLE d'une mission : les points conservés en base après la course.
 */
@Repository
public interface TraceLivraisonRepository extends ReactiveCrudRepository<TraceLivraison, UUID> {

    /** Tous les points d'une mission, du plus ancien au plus récent (pour rejouer le trajet). */
    Flux<TraceLivraison> findByDeliveryIdOrderByReleveLeAsc(UUID deliveryId);

    /**
     * Ajoute un point à la piste durable — SAUF si la mission a été marquée
     * effacée (RGPD). La garde est dans le {@code WHERE EXISTS} de l'INSERT, pas
     * dans un contrôle applicatif préalable : sans quoi un point arrivé entre la
     * vérification et l'écriture passerait (course TOCTOU). Une mission dont
     * {@code trace_effacee_le} est posé n'enregistre plus jamais de piste, même
     * si le livreur continue d'envoyer sa position.
     *
     * <p>{@code created_at}/{@code updated_at} sont posés par la base (comme les
     * autres lignes de piste), d'où l'absence de l'entité ici : on insère des
     * valeurs, pas un agrégat.
     *
     * @return 1 si le point a été inséré, 0 si la mission est effacée (ou absente).
     */
    @Modifying
    @Query("""
            INSERT INTO delivery_trace (delivery_id, latitude, longitude, releve_le, created_at, updated_at)
            SELECT :deliveryId, :latitude, :longitude, :releveLe, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
             WHERE EXISTS (SELECT 1 FROM delivery d
                            WHERE d.id = :deliveryId AND d.trace_effacee_le IS NULL)
            """)
    Mono<Integer> ajouterSiNonEfface(UUID deliveryId, double latitude, double longitude,
                                     LocalDateTime releveLe);

    /**
     * Pose le marqueur « piste effacée » sur les missions touchant la personne
     * effacée, pour que plus aucun point ne soit recréé après coup. Idempotent
     * ({@code COALESCE} garde le premier horodatage). Même ciblage que
     * {@link #supprimerPour} : acheteur ({@code delivery.auth_user_id}) ET livreur
     * ({@code delivery.livreur_id}). À appeler AVANT {@link #supprimerPour}.
     *
     * @return le nombre de missions marquées.
     */
    @Modifying
    @Query("""
            UPDATE delivery
               SET trace_effacee_le = COALESCE(trace_effacee_le, CURRENT_TIMESTAMP)
             WHERE auth_user_id = :subjectId
                OR livreur_id IN (SELECT id FROM livreur WHERE auth_user_id = :subjectId)
            """)
    Mono<Integer> marquerEffaceePour(String subjectId);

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
