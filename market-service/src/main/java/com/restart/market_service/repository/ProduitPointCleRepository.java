package com.restart.market_service.repository;

import com.restart.market_service.entities.ProduitPointCle;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les points-cles (puces) d'un produit, dans l'ordre de leur position. */
@Repository
public interface ProduitPointCleRepository extends ReactiveCrudRepository<ProduitPointCle, UUID> {

    Flux<ProduitPointCle> findByProduitIdOrderByPositionAsc(UUID produitId);

    Mono<Void> deleteByProduitId(UUID produitId);
}
