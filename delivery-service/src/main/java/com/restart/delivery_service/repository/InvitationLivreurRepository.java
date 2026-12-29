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
     * l'invité. Les gardes sont TOUTES dans la requête, donc atomiques (pas de
     * fenêtre entre un contrôle et l'écriture) :
     * <ul>
     *   <li>{@code statut = 'EN_ATTENTE'} + {@code expire_le >} maintenant : une
     *       invitation échue, révoquée ou déjà acceptée rend {@code 0} ligne ;</li>
     *   <li>le partenaire émetteur doit être ENCORE APPROUVÉ, actif et non
     *       anonymisé ({@code EXISTS} sur {@code partenaire}) : une invitation
     *       émise avant une suspension / un refus / un effacement ne crée plus de
     *       livreur. Un partenaire suspendu ne gagne pas de flotte par une
     *       invitation dormante.</li>
     * </ul>
     * C'est l'écriture qui tranche, jamais une lecture préalable.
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
               AND EXISTS (SELECT 1 FROM partenaire p
                            WHERE p.id = invitation_livreur.partenaire_id
                              AND p.statut = 'APPROUVE'
                              AND p.actif = TRUE
                              AND p.anonymise_le IS NULL)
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

    /**
     * Efface (RGPD art. 17) les coordonnées de contact portées par des invitations
     * liées à une personne, qu'elle en soit :
     * <ul>
     *   <li>l'INVITÉ qui a accepté ({@code accepte_par = :subjectId}) — le nom et
     *       le contact qu'il avait communiqués ;</li>
     *   <li>le PARTENAIRE émetteur ({@code partenaire_id} d'un partenaire dont le
     *       compte est {@code :subjectId}) — les contacts de tiers qu'il avait
     *       saisis pour inviter.</li>
     * </ul>
     * Les lignes RESTENT (trace de l'invitation, statut), mais {@code nom},
     * {@code telephone} et {@code email} passent à NULL — ainsi que les RÉFÉRENCES
     * de pièces téléversées au moment de l'invitation ({@code piece_identite_ref},
     * {@code permis_ref}, {@code photo_profil_ref}) : ce sont des pointeurs vers des
     * documents personnels (pièce d'identité, permis, photo), de la PII au même
     * titre que le nom, à ne pas laisser reconstituables après effacement.
     * Idempotent.
     *
     * @return le nombre d'invitations anonymisées.
     */
    @Modifying
    @Query("""
            UPDATE invitation_livreur
               SET nom = NULL,
                   telephone = NULL,
                   email = NULL,
                   piece_identite_ref = NULL,
                   permis_ref = NULL,
                   photo_profil_ref = NULL,
                   updated_at = CURRENT_TIMESTAMP
             WHERE accepte_par = :subjectId
                OR partenaire_id IN (SELECT id FROM partenaire WHERE auth_user_id = :subjectId)
            """)
    Mono<Integer> anonymiserPour(String subjectId);
}
