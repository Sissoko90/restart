package com.restart.market_service.repository;

import com.restart.market_service.entities.BoutiqueImage;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** La galerie d'affiches d'une boutique, par reference a media-service. */
@Repository
public interface BoutiqueImageRepository extends ReactiveCrudRepository<BoutiqueImage, UUID> {

    Flux<BoutiqueImage> findByBoutiqueIdOrderByOrdreAsc(UUID boutiqueId);

    Mono<Void> deleteByBoutiqueId(UUID boutiqueId);
}
