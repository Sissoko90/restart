package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Vehicule;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.util.UUID;

@Repository
public interface VehiculeRepository extends ReactiveCrudRepository<Vehicule, UUID> {

    Flux<Vehicule> findByLivreurId(UUID livreurId);

    /** Tous les véhicules, page par page (plus récents d'abord). */
    Flux<Vehicule> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Les véhicules d'un livreur, page par page (plus récents d'abord). */
    Flux<Vehicule> findByLivreurIdOrderByCreatedAtDesc(UUID livreurId, Pageable pageable);
}
