package com.restart.order_service.repository;

import com.restart.order_service.entities.CommandeOutbox;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface CommandeOutboxRepository extends ReactiveCrudRepository<CommandeOutbox, UUID> {

    /** Les messages non encore publies, dans l'ordre d'ecriture. */
    @Query("""
            SELECT * FROM commande_outbox
             WHERE envoye = FALSE
             ORDER BY created_at
             LIMIT :plafond
            """)
    Flux<CommandeOutbox> aEnvoyer(int plafond);

    @Modifying
    @Query("""
            UPDATE commande_outbox
               SET envoye = TRUE, envoye_le = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> marquerEnvoye(UUID id);

    @Modifying
    @Query("UPDATE commande_outbox SET tentatives = tentatives + 1, updated_at = CURRENT_TIMESTAMP WHERE id = :id")
    Mono<Integer> incrementerTentatives(UUID id);
}
