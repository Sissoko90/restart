package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.InboxMessage;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface InboxRepository extends ReactiveCrudRepository<InboxMessage, UUID> {

    /**
     * Enregistre la clé SI elle est nouvelle, en UNE instruction atomique :
     * {@code ON CONFLICT (cle) DO NOTHING}. C'est le pivot de l'idempotence de
     * consommation — pas de lecture-puis-écriture (fenêtre de course), pas de
     * doublon sur une re-livraison Kafka.
     *
     * @return 1 si la clé était nouvelle (traiter), 0 si déjà vue (absorber).
     */
    @Modifying
    @Query("""
            INSERT INTO inbox (id, cle, type_evenement, traite_le, created_at, updated_at)
            VALUES (gen_random_uuid(), :cle, :typeEvenement, CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (cle) DO NOTHING
            """)
    Mono<Integer> enregistrerSiNouveau(String cle, String typeEvenement);
}
