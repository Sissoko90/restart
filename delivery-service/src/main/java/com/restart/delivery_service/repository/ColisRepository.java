package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Colis;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.util.UUID;

@Repository
public interface ColisRepository extends ReactiveCrudRepository<Colis, UUID> {

    Flux<Colis> findByDeliveryId(UUID deliveryId);
}
