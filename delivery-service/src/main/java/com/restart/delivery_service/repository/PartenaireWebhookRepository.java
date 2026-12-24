package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.PartenaireWebhook;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La configuration de rappel d'un partenaire : une seule ligne par partenaire
 * ({@code partenaire_id} unique).
 */
@Repository
public interface PartenaireWebhookRepository
        extends ReactiveCrudRepository<PartenaireWebhook, UUID> {

    /** La config (active ou non) d'un partenaire, pour l'admin et la mise à jour. */
    Mono<PartenaireWebhook> findByPartenaireId(UUID partenaireId);

    /** La config ACTIVE d'un partenaire, pour décider d'enfiler un envoi. */
    Mono<PartenaireWebhook> findByPartenaireIdAndActifTrue(UUID partenaireId);
}
