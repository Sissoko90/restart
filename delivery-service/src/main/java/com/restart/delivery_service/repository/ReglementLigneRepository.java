package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.ReglementLigne;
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
}
