package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Vehicule;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.util.UUID;

@Repository
public interface VehiculeRepository extends ReactiveCrudRepository<Vehicule, UUID> {

    Flux<Vehicule> findByLivreurId(UUID livreurId);
}
