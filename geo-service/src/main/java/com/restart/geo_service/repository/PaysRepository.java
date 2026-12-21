package com.restart.geo_service.repository;

import com.restart.geo_service.entities.Pays;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface PaysRepository extends ReactiveCrudRepository<Pays, String> {

    /** Les pays ouverts (actifs), pour le formulaire d'adresse du front. */
    Flux<Pays> findByActifTrueOrderByNom();
}
