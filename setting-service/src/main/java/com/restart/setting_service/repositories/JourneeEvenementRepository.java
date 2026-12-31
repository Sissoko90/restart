package com.restart.setting_service.repositories;

import com.restart.setting_service.entities.JourneeEvenement;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les « cases » du calendrier d'un evenement. */
public interface JourneeEvenementRepository extends ReactiveCrudRepository<JourneeEvenement, UUID> {

    /** Les journees d'un evenement, triees par ordre puis jour. */
    Flux<JourneeEvenement> findByEvenementIdOrderByOrdreAscJourAsc(UUID evenementId);

    /** Efface toutes les journees d'un evenement (remplacement complet du calendrier). */
    Mono<Void> deleteByEvenementId(UUID evenementId);
}
