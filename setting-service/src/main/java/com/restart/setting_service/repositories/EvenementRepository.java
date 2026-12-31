package com.restart.setting_service.repositories;

import com.restart.setting_service.entities.Evenement;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les evenements commerciaux. */
public interface EvenementRepository extends ReactiveCrudRepository<Evenement, UUID> {

    /** L'evenement joignable publiquement par son adresse. */
    Mono<Evenement> findBySlug(String slug);

    /**
     * Les evenements ACTIFS, pour la liste publique : tries par position puis
     * date. Le statut fin (TERMINE) est derive a la lecture, pas filtre ici.
     */
    @Query("SELECT * FROM evenement WHERE actif = TRUE ORDER BY position ASC, created_at DESC")
    Flux<Evenement> actifs();

    /** Tous les evenements, pour l'administration (quel que soit leur etat). */
    @Query("SELECT * FROM evenement ORDER BY position ASC, created_at DESC")
    Flux<Evenement> toutes();
}
