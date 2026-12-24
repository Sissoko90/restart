package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.OutboxMessage;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface OutboxRepository extends ReactiveCrudRepository<OutboxMessage, UUID> {

    /** Les messages non encore publiés, dans l'ordre d'écriture. */
    @Query("""
            SELECT * FROM outbox
             WHERE envoye = FALSE
             ORDER BY created_at
             LIMIT :plafond
            """)
    Flux<OutboxMessage> aEnvoyer(int plafond);

    @Modifying
    @Query("""
            UPDATE outbox
               SET envoye = TRUE, envoye_le = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> marquerEnvoye(UUID id);

    @Modifying
    @Query("UPDATE outbox SET tentatives = tentatives + 1, updated_at = CURRENT_TIMESTAMP WHERE id = :id")
    Mono<Integer> incrementerTentatives(UUID id);
}
