package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Livreur;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface LivreurRepository extends ReactiveCrudRepository<Livreur, UUID> {

    Mono<Livreur> findByAuthUserId(String authUserId);

    /** Un compte n'est rattaché qu'à UN livreur : garde l'unicité à la création. */
    Mono<Boolean> existsByAuthUserId(String authUserId);

    /** La flotte, page par page (plus récents d'abord). */
    Flux<Livreur> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** La flotte filtrée par activité (actifs seuls, ou désactivés seuls). */
    Flux<Livreur> findByActifOrderByCreatedAtDesc(boolean actif, Pageable pageable);

    /** Candidats au dispatch : actifs et pas au-delà de leur capacité. */
    @Query("""
            SELECT * FROM livreur
             WHERE actif = TRUE
               AND type_prestation = :typePrestation
               AND (capacite_max IS NULL OR charge_courante < capacite_max)
            """)
    Flux<Livreur> candidats(String typePrestation);

    /** Ajuste la charge courante (contrainte dure de capacité du dispatch). */
    @Modifying
    @Query("""
            UPDATE livreur
               SET charge_courante = GREATEST(0, charge_courante + :delta),
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> ajusterCharge(UUID id, int delta);

    /**
     * Efface (RGPD art. 17) l'identité d'un livreur : nom et téléphone. La ligne
     * est CONSERVÉE — elle est référencée par des missions et des lignes de
     * règlement (écritures à conserver) — mais passée {@code actif = FALSE} : un
     * livreur sans compte ne doit plus être proposé au dispatch (voir
     * {@link #candidats(String)}, qui filtre {@code actif = TRUE}). Même principe
     * qu'une boutique anonymisée passée SUSPENDUE dans market-service.
     *
     * <p>{@code auth_user_id} reste en place : jeton opaque une fois l'identité
     * effacée dans auth-service. Idempotent.
     *
     * @return le nombre de livreurs anonymisés (0 ou 1 : {@code auth_user_id} est unique).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET nom = NULL,
                   telephone = NULL,
                   actif = FALSE,
                   updated_at = CURRENT_TIMESTAMP
             WHERE auth_user_id = :subjectId
            """)
    Mono<Integer> anonymiserPour(String subjectId);
}
