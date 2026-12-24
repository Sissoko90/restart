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
     * Active ou désactive un véhicule en une écriture ciblée.
     *
     * @return le nombre de lignes modifiées (0 = introuvable, 1 = fait).
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET actif = :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> definirActif(UUID id, boolean actif);
}
