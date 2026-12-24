package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.PartenaireWebhook;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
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

    /**
     * Effacement RGPD : désactive la config de rappel du partenaire rattaché au
     * compte effacé, pour que delivery cesse de notifier un compte dont l'identité
     * a disparu. Clé par {@code auth_user_id} via le partenaire (la config est clé
     * par {@code partenaire_id}). Écriture ciblée, idempotente.
     *
     * @return le nombre de configs désactivées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE partenaire_webhook
               SET actif = FALSE, updated_at = CURRENT_TIMESTAMP
             WHERE actif = TRUE
               AND partenaire_id IN (SELECT id FROM partenaire WHERE auth_user_id = :subjectId)
            """)
    Mono<Integer> desactiverPourSujet(String subjectId);
}
