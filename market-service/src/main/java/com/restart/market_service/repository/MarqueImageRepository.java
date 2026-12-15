package com.restart.market_service.repository;

import com.restart.market_service.entities.MarqueImage;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** La galerie d'affiches d'une marque, par reference a media-service. */
@Repository
public interface MarqueImageRepository extends ReactiveCrudRepository<MarqueImage, UUID> {

    Flux<MarqueImage> findByMarqueIdOrderByOrdreAsc(UUID marqueId);

    Mono<Void> deleteByMarqueId(UUID marqueId);
}
