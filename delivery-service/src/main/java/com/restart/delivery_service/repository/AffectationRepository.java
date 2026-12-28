package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Affectation;
import com.restart.delivery_service.enums.StatutAffectation;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

@Repository
public interface AffectationRepository extends ReactiveCrudRepository<Affectation, UUID> {

    Flux<Affectation> findByDeliveryId(UUID deliveryId);

    Flux<Affectation> findByDeliveryIdAndStatut(UUID deliveryId, StatutAffectation statut);

    /**
     * Les offres encore ouvertes d'un livreur, pour SON portail. {@code OFFERTE}
     * et NON échues ({@code expire_le}) : une offre expirée mais pas encore balayée
     * ne doit pas s'afficher comme acceptable (même échéance que le verrou
     * d'acceptation). Les plus récentes d'abord.
     */
    @Query("""
            SELECT * FROM affectation
             WHERE livreur_id = :livreurId AND statut = 'OFFERTE'
               AND (expire_le IS NULL OR expire_le > CURRENT_TIMESTAMP)
             ORDER BY offert_le DESC
            """)
    Flux<Affectation> offresEnCoursDuLivreur(UUID livreurId);

    /**
     * Les offres encore ouvertes d'un PARTENAIRE, pour son API machine-à-machine.
     * Même règle que pour le livreur : {@code OFFERTE} et non échue, plus récentes
     * d'abord. Une offre PARTNER_MANAGED porte {@code partenaire_id} (et pas
     * {@code livreur_id}), diffusée au système du partenaire qui l'accepte ensuite.
     */
    @Query("""
            SELECT * FROM affectation
             WHERE partenaire_id = :partenaireId AND statut = 'OFFERTE'
               AND (expire_le IS NULL OR expire_le > CURRENT_TIMESTAMP)
             ORDER BY offert_le DESC
            """)
    Flux<Affectation> offresEnCoursDuPartenaire(UUID partenaireId);

    /**
     * Acceptation protégée par verrou optimiste : {@code WHERE statut='OFFERTE'}.
     * Deux livreurs ne peuvent pas accepter la même mission — la seconde touche
     * 0 ligne. L'index unique partiel en base est le filet.
     *
     * <p>L'ÉCHÉANCE est imposée ICI, dans la condition atomique, et pas seulement
     * par le balayeur périodique : entre l'instant où une offre expire et le
     * passage du balayeur qui la clôt, elle resterait {@code OFFERTE} et donc
     * acceptable. {@code expire_le > CURRENT_TIMESTAMP} ferme cette fenêtre quel
     * que soit le rythme du balayeur ; une offre échue touche 0 ligne (conflit).
     *
     * @return 1 si acceptée, 0 si l'offre n'était plus OFFERTE ou était échue.
     */
    @Modifying
    @Query("""
            UPDATE affectation
               SET statut = 'ACCEPTEE', repondu_le = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = 'OFFERTE'
               AND (expire_le IS NULL OR expire_le > CURRENT_TIMESTAMP)
            """)
    Mono<Integer> accepter(UUID id);

    @Modifying
    @Query("""
            UPDATE affectation
               SET statut = 'REFUSEE', repondu_le = CURRENT_TIMESTAMP,
                   motif = :motif, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = 'OFFERTE'
            """)
    Mono<Integer> refuser(UUID id, String motif);

    /** Clôt les offres échues (balayeur). */
    @Modifying
    @Query("""
            UPDATE affectation
               SET statut = 'EXPIREE', updated_at = CURRENT_TIMESTAMP
             WHERE statut = 'OFFERTE' AND expire_le < :maintenant
            """)
    Mono<Integer> expirerEchues(LocalDateTime maintenant);

    /**
     * Clôt les offres SŒURS quand une offre de la même mission est acceptée.
     * Les autres propositions deviennent sans objet : inutile de laisser des
     * livreurs répondre à une mission déjà prise. Best-effort (ne conditionne
     * pas l'acceptation), d'où l'exclusion de celle qu'on vient d'accepter.
     */
    @Modifying
    @Query("""
            UPDATE affectation
               SET statut = 'EXPIREE', updated_at = CURRENT_TIMESTAMP
             WHERE delivery_id = :deliveryId AND statut = 'OFFERTE' AND id <> :sauf
            """)
    Mono<Integer> expirerAutresOffres(UUID deliveryId, UUID sauf);

    /**
     * Révoque TOUTES les affectations encore vives d'une mission — l'offre acceptée
     * comme les offres en attente — lors d'une RÉAFFECTATION. Nécessaire pour libérer
     * l'index unique partiel (une seule {@code ACCEPTEE} par mission) : sans cela, une
     * nouvelle acceptation entrerait en collision avec l'ancienne. Les lignes closes
     * restent au registre (historique d'affectation).
     *
     * @return le nombre d'affectations révoquées.
     */
    @Modifying
    @Query("""
            UPDATE affectation
               SET statut = 'EXPIREE', updated_at = CURRENT_TIMESTAMP
             WHERE delivery_id = :deliveryId AND statut IN ('OFFERTE', 'ACCEPTEE')
            """)
    Mono<Integer> revoquerActives(UUID deliveryId);
}
