package com.restart.geo_service.repository;

import com.restart.geo_service.entities.PaysNiveau;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface PaysNiveauRepository extends ReactiveCrudRepository<PaysNiveau, String> {

    Flux<PaysNiveau> findByPaysCodeOrderByPosition(String paysCode);

    Mono<Void> deleteByPaysCode(String paysCode);
}
