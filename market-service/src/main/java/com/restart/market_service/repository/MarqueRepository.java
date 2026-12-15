package com.restart.market_service.repository;

import com.restart.market_service.entities.Marque;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Le referentiel des marques, transverse aux boutiques. */
@Repository
public interface MarqueRepository extends ReactiveCrudRepository<Marque, UUID> {

    Mono<Marque> findBySlug(String slug);

    /** Les marques ACTIVES, triees comme l'ecran les affiche (position puis nom). */
    @Query("SELECT * FROM marque WHERE actif = TRUE ORDER BY position, nom")
    Flux<Marque> actives();

    /** TOUTES les marques (actives ou non), pour l'administration. */
    @Query("SELECT * FROM marque ORDER BY position, nom")
    Flux<Marque> toutes();
}
