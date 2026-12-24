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

    /** Les livreurs rattachés à un partenaire (son portail), plus récents d'abord. */
    Flux<Livreur> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId);

    /** Nombre de livreurs rattachés à un partenaire (stats). */
    Mono<Long> countByPartenaireId(UUID partenaireId);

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
     * Met à jour les champs d'exploitation d'un livreur en UNE écriture ciblée
     * (jamais de read-modify-save : voir {@code FleetService}). N'écrit ni le
     * compte ({@code auth_user_id}, posé à la création), ni la charge courante
     * (gérée par {@link #ajusterCharge(UUID, int)}).
     *
     * <h3>Gardé sur {@code anonymise_le IS NULL}</h3>
     *
     * Un livreur dont l'identité a été effacée (RGPD) n'est plus modifiable :
     * la condition empêche qu'un nom ou un téléphone soit réécrit sur une ligne
     * anonymisée. {@code 0} ligne touchée = soit introuvable, soit effacée —
     * c'est l'appelant qui tranche en relisant.
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET nom = :nom,
                   telephone = :telephone,
                   type_prestation = :typePrestation,
                   partenaire_id = :partenaireId,
                   zone_base_id = :zoneBaseId,
                   capacite_max = :capaciteMax,
                   vehicule_id = :vehiculeId,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
            """)
    Mono<Integer> majExploitation(UUID id, String nom, String telephone,
                                  String typePrestation, UUID partenaireId,
                                  UUID zoneBaseId, Integer capaciteMax, UUID vehiculeId);

    /**
     * Active ou désactive un livreur en une écriture ciblée. Gardé sur
     * {@code anonymise_le IS NULL} : un compte effacé ne se réactive pas.
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET actif = :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
            """)
    Mono<Integer> definirActif(UUID id, boolean actif);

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
                   anonymise_le = COALESCE(anonymise_le, CURRENT_TIMESTAMP),
                   updated_at = CURRENT_TIMESTAMP
             WHERE auth_user_id = :subjectId
            """)
    Mono<Integer> anonymiserPour(String subjectId);
}
