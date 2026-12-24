package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Vehicule;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface VehiculeRepository extends ReactiveCrudRepository<Vehicule, UUID> {

    Flux<Vehicule> findByLivreurId(UUID livreurId);

    /** Tous les véhicules, page par page (plus récents d'abord). */
    Flux<Vehicule> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Les véhicules d'un livreur, page par page (plus récents d'abord). */
    Flux<Vehicule> findByLivreurIdOrderByCreatedAtDesc(UUID livreurId, Pageable pageable);

    /** Les véhicules d'un partenaire (son portail), plus récents d'abord. */
    Flux<Vehicule> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId);

    /**
     * Met à jour un véhicule en une écriture ciblée (jamais de read-modify-save,
     * qui perdrait une écriture concurrente faute de verrou). {@code partenaire_id}
     * n'est pas touché : il est posé à la création.
     *
     * @return le nombre de lignes modifiées (0 = introuvable, 1 = fait).
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET type = :type,
                   immatriculation = :immatriculation,
                   capacite_poids_grammes = :capacitePoidsGrammes,
                   livreur_id = :livreurId,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> majExploitation(UUID id, String type, String immatriculation,
                                  Integer capacitePoidsGrammes, UUID livreurId);

    /**
     * (Dés)activation ADMINISTRATIVE d'un véhicule. Pose {@code suspendu_par_admin}
     * à l'inverse de {@code actif} (désactiver = suspendre, réactiver = lever). Ce
     * marqueur n'est écrit QUE par ce chemin admin : une suspension admin n'est pas
     * contournable depuis le portail partenaire (voir {@link #definirActifDuPartenaire}).
     *
     * @return le nombre de lignes modifiées (0 = introuvable, 1 = fait).
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET actif = :actif,
                   suspendu_par_admin = NOT :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> definirActif(UUID id, boolean actif);

    /**
     * Variante PORTÉE PARTENAIRE de {@link #majExploitation}. Le périmètre
     * ({@code partenaire_id = :partenaireId}) est imposé DANS la requête : un
     * partenaire ne modifie que SES véhicules, sans fenêtre entre contrôle et
     * écriture. Zéro ligne = pas le sien → 404 opaque.
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET type = :type,
                   immatriculation = :immatriculation,
                   capacite_poids_grammes = :capacitePoidsGrammes,
                   livreur_id = :livreurId,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
            """)
    Mono<Integer> majExploitationDuPartenaire(UUID id, UUID partenaireId, String type,
                                              String immatriculation,
                                              Integer capacitePoidsGrammes, UUID livreurId);

    /**
     * (Dés)active un véhicule depuis le PORTAIL PARTENAIRE (périmètre imposé). C'est
     * un interrupteur d'EXPLOITATION : il n'écrit jamais {@code suspendu_par_admin}
     * et ne réactive pas ({@code :actif = TRUE}) un véhicule suspendu par un admin
     * ({@code 0} ligne → 404 opaque). La désactivation reste toujours permise.
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET actif = :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
               AND (:actif = FALSE OR suspendu_par_admin = FALSE)
            """)
    Mono<Integer> definirActifDuPartenaire(UUID id, UUID partenaireId, boolean actif);
}
