package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.InvitationLivreur;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface InvitationLivreurRepository extends ReactiveCrudRepository<InvitationLivreur, UUID> {

    /** Les invitations d'un partenaire (son portail), plus récentes d'abord. */
    Flux<InvitationLivreur> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId);

    /** Retrouve une invitation par l'empreinte de son jeton (le clair n'est jamais stocké). */
    Mono<InvitationLivreur> findByTokenHash(String tokenHash);

    /**
     * RÉCLAME une invitation à USAGE UNIQUE : la passe {@code ACCEPTEE} au nom de
     * l'invité. La garde {@code statut = 'EN_ATTENTE'} + {@code expire_le >} maintenant
     * est DANS la requête : deux acceptations concurrentes se départagent sans
     * fenêtre, et une invitation échue, révoquée ou déjà acceptée rend {@code 0}
     * ligne. C'est l'écriture qui tranche, pas une lecture préalable.
     *
     * @return le nombre de lignes modifiées (0 = non réclamable, 1 = réclamée).
     */
    @Modifying
    @Query("""
            UPDATE invitation_livreur
               SET statut = 'ACCEPTEE',
                   accepte_par = :sub,
                   accepte_le = CURRENT_TIMESTAMP,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND statut = 'EN_ATTENTE'
               AND expire_le > CURRENT_TIMESTAMP
            """)
    Mono<Integer> reclamer(UUID id, String sub);

    /**
     * RÉVOQUE une invitation encore ouverte, PÉRIMÈTRE PARTENAIRE imposé dans la
     * requête ({@code partenaire_id = :partenaireId}) : un partenaire ne révoque que
     * les siennes, et seulement tant qu'elles sont {@code EN_ATTENTE}. Zéro ligne =
     * pas la sienne, ou déjà close → 404 opaque.
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE invitation_livreur
               SET statut = 'REVOQUEE',
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
               AND statut = 'EN_ATTENTE'
            """)
    Mono<Integer> revoquerDuPartenaire(UUID id, UUID partenaireId);
}
