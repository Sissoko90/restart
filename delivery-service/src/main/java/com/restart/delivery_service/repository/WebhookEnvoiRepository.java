package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.WebhookEnvoi;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * L'outbox HTTP des webhooks partenaire. Le relais lit les envois DUS puis les
 * fait avancer par des écritures CIBLÉES (jamais de relecture-réécriture) :
 * chaque transition est gardée sur {@code statut='A_ENVOYER'} dans le WHERE, pour
 * qu'un double passage (ou deux instances du relais) ne traite pas deux fois le
 * même envoi.
 */
@Repository
public interface WebhookEnvoiRepository extends ReactiveCrudRepository<WebhookEnvoi, UUID> {

    /** Les envois dus (à tenter maintenant), les plus anciens d'abord, bornés. */
    @Query("""
            SELECT * FROM partenaire_webhook_envoi
             WHERE statut = 'A_ENVOYER' AND prochaine_tentative_le <= :maintenant
             ORDER BY prochaine_tentative_le ASC
             LIMIT :lot
            """)
    Flux<WebhookEnvoi> dus(LocalDateTime maintenant, int lot);

    /** Succès : l'envoi est marqué ENVOYE. Gardé sur A_ENVOYER (idempotent). */
    @Modifying
    @Query("""
            UPDATE partenaire_webhook_envoi
               SET statut = 'ENVOYE', updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = 'A_ENVOYER'
            """)
    Mono<Integer> marquerEnvoye(UUID id);

    /** Échec réessayable : tentative + 1, prochaine échéance repoussée (backoff). */
    @Modifying
    @Query("""
            UPDATE partenaire_webhook_envoi
               SET tentatives = tentatives + 1,
                   prochaine_tentative_le = :prochaine,
                   derniere_erreur = :erreur,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = 'A_ENVOYER'
            """)
    Mono<Integer> reprogrammer(UUID id, LocalDateTime prochaine, String erreur);

    /** Échec définitif (plafond de tentatives atteint) : l'envoi passe ECHEC. */
    @Modifying
    @Query("""
            UPDATE partenaire_webhook_envoi
               SET statut = 'ECHEC', tentatives = tentatives + 1,
                   derniere_erreur = :erreur, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = 'A_ENVOYER'
            """)
    Mono<Integer> marquerEchec(UUID id, String erreur);

    /**
     * Effacement RGPD : annule (ECHEC) les envois ENCORE EN ATTENTE du partenaire
     * rattaché au compte effacé, pour ne plus retenter de notifier un compte effacé.
     * Gardé sur {@code A_ENVOYER} (un envoi déjà parti ou déjà en échec ne bouge
     * pas). Le motif stocké ne porte aucune donnée personnelle.
     *
     * @return le nombre d'envois annulés.
     */
    @Modifying
    @Query("""
            UPDATE partenaire_webhook_envoi
               SET statut = 'ECHEC', derniere_erreur = 'partenaire efface',
                   updated_at = CURRENT_TIMESTAMP
             WHERE statut = 'A_ENVOYER'
               AND partenaire_id IN (SELECT id FROM partenaire WHERE auth_user_id = :subjectId)
            """)
    Mono<Integer> annulerEnAttentePourSujet(String subjectId);
}
