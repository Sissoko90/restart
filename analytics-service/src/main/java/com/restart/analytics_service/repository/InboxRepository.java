package com.restart.analytics_service.repository;

import com.restart.analytics_service.entities.InboxMessage;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface InboxRepository extends ReactiveCrudRepository<InboxMessage, UUID> {

    /**
     * Enregistre la cle SI elle est nouvelle, en UNE instruction atomique :
     * {@code ON CONFLICT (cle) DO NOTHING}. Pivot de l'idempotence de consommation
     * — pas de lecture-puis-ecriture (fenetre de course), pas de doublon sur une
     * re-livraison Kafka.
     *
     * @return 1 si la cle etait nouvelle (traiter), 0 si deja vue (absorber).
     */
    @Modifying
    @Query("""
            INSERT INTO inbox_message (id, cle, type_evenement, traite_le, created_at, updated_at)
            VALUES (gen_random_uuid(), :cle, :typeEvenement, CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (cle) DO NOTHING
            """)
    Mono<Integer> enregistrerSiNouveau(String cle, String typeEvenement);
}
