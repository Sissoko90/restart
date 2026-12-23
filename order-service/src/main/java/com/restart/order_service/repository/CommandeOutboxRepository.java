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

    /**
     * Marque la ligne publiée ET VIDE son payload. Le payload porte les PII de
     * destination (destinataire, téléphone, adresse) : ce n'est qu'une enveloppe
     * de transport, pas une pièce à conserver. Une fois {@code envoye=TRUE} le
     * relais ne la relit jamais ({@code aEnvoyer} filtre {@code envoye=FALSE}) ;
     * garder le payload laisserait ces PII en base indéfiniment, hors de portée
     * de l'effacement. On les efface donc dès l'accusé du courtier — elles
     * n'existent que le temps du vol.
     */
    @Modifying
    @Query("""
            UPDATE commande_outbox
               SET envoye = TRUE, envoye_le = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP,
                   payload = ''
             WHERE id = :id
            """)
    Mono<Integer> marquerEnvoye(UUID id);

    @Modifying
    @Query("UPDATE commande_outbox SET tentatives = tentatives + 1, updated_at = CURRENT_TIMESTAMP WHERE id = :id")
    Mono<Integer> incrementerTentatives(UUID id);
}
