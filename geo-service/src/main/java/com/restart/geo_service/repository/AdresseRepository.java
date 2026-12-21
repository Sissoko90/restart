package com.restart.geo_service.repository;

import com.restart.geo_service.entities.Adresse;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface AdresseRepository extends ReactiveCrudRepository<Adresse, String> {

    Flux<Adresse> findByAuthUserIdOrderByCreatedAtDesc(String authUserId);
}
