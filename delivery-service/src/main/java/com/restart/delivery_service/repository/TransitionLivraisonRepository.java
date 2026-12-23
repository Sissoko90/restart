package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.TransitionLivraison;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.util.UUID;

@Repository
public interface TransitionLivraisonRepository
        extends ReactiveCrudRepository<TransitionLivraison, UUID> {

    Flux<TransitionLivraison> findByDeliveryIdOrderByCreatedAt(UUID deliveryId);
}
