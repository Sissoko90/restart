package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutPartenaire;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.UUID;

@Repository
public interface PartenaireRepository extends ReactiveCrudRepository<Partenaire, UUID> {

    Flux<Partenaire> findByActifTrue();

    /** Le partenaire d'un compte : clé du portail partenaire. */
    Mono<Partenaire> findByAuthUserId(String authUserId);

    /** Un compte ne porte qu'UNE adhésion : garde l'unicité au dépôt. */
    Mono<Boolean> existsByAuthUserId(String authUserId);

    /**
     * Ce compte a-t-il une adhésion VIVANTE (EN_ATTENTE ou APPROUVE, non effacée) ?
     *
     * <p>Lecture interne pour le garde-fou bidirectionnel : market interroge
     * delivery avant d'ouvrir une boutique — un partenaire logistique (même en
     * attente de validation) ne peut pas tenir une boutique. Un dossier REFUSE ou
     * un compte effacé ({@code anonymise_le}) ne compte pas : le compte est de
     * nouveau libre d'ouvrir une boutique.
     */
    @Query("""
            SELECT EXISTS(
                SELECT 1 FROM partenaire
                 WHERE auth_user_id = :authUserId
                   AND statut <> 'REFUSE'
                   AND anonymise_le IS NULL)
            """)
    Mono<Boolean> existeAdhesionVivante(String authUserId);

    /** Toutes les adhésions, page par page (plus récentes d'abord). */
    Flux<Partenaire> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Les adhésions d'un statut donné (file de validation : EN_ATTENTE). */
    Flux<Partenaire> findByStatutOrderByCreatedAtDesc(StatutPartenaire statut, Pageable pageable);

    /** Compte les adhésions d'un statut (KPIs admin). */
    Mono<Long> countByStatut(StatutPartenaire statut);

    /**
     * Approuve une demande EN ATTENTE en une écriture ciblée : fixe le statut,
     * rend le partenaire actif (donc dispatchable) et pose les conditions
     * commerciales (part OU forfait, zones). Gardé sur {@code statut = 'EN_ATTENTE'}
     * (on n'approuve pas deux fois, ni un refusé) ET {@code anonymise_le IS NULL}.
     *
     * @return le nombre de lignes modifiées (0 = introuvable / pas en attente / effacé).
     */
    @Modifying
    @Query("""
            UPDATE partenaire
               SET statut = 'APPROUVE',
                   actif = TRUE,
                   part_remuneration_pourcent = :partPourcent,
                   forfait = :forfait,
                   zones_couvertes = :zonesCouvertes,
                   decide_le = CURRENT_TIMESTAMP,
                   decide_par = :decidePar,
                   motif_refus = NULL,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND statut = 'EN_ATTENTE'
               AND anonymise_le IS NULL
            """)
    Mono<Integer> approuver(UUID id, BigDecimal partPourcent, Long forfait,
                            String zonesCouvertes, String decidePar);

    /**
     * Refuse une demande EN ATTENTE : statut REFUSE, inactif, motif rendu au
     * demandeur. Gardé comme {@link #approuver}.
     *
     * @return le nombre de lignes modifiées (0 = introuvable / pas en attente / effacé).
     */
    @Modifying
    @Query("""
            UPDATE partenaire
               SET statut = 'REFUSE',
                   actif = FALSE,
                   motif_refus = :motif,
                   decide_le = CURRENT_TIMESTAMP,
                   decide_par = :decidePar,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND statut = 'EN_ATTENTE'
               AND anonymise_le IS NULL
            """)
    Mono<Integer> refuser(UUID id, String motif, String decidePar);

    /**
     * Met en pause ou réactive un partenaire APPROUVÉ (disponibilité
     * opérationnelle). Gardé sur {@code statut = 'APPROUVE'} (une demande en
     * attente ou refusée n'a pas de disponibilité à basculer) et
     * {@code anonymise_le IS NULL} (un compte effacé ne se réactive pas).
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE partenaire
               SET actif = :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND statut = 'APPROUVE'
               AND anonymise_le IS NULL
            """)
    Mono<Integer> definirActif(UUID id, boolean actif);

    /**
     * Modifie les conditions d'un partenaire (nom, contact, zones, rémunération)
     * en une écriture ciblée. Ne touche NI au compte, NI au statut d'adhésion.
     * Gardé sur {@code anonymise_le IS NULL}.
     *
     * @return le nombre de lignes modifiées (0 = introuvable / effacé).
     */
    @Modifying
    @Query("""
            UPDATE partenaire
               SET nom = :nom,
                   contact_email = :contactEmail,
                   contact_telephone = :contactTelephone,
                   zones_couvertes = :zonesCouvertes,
                   part_remuneration_pourcent = :partPourcent,
                   forfait = :forfait,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
            """)
    Mono<Integer> majConditions(UUID id, String nom, String contactEmail,
                                String contactTelephone, String zonesCouvertes,
                                BigDecimal partPourcent, Long forfait);

    /**
     * Efface (RGPD art. 17) l'identité de contact d'un partenaire rattaché au
     * compte effacé : nom et coordonnées. La ligne est CONSERVÉE (référencée par
     * des missions et des lignes de règlement), désactivée, et marquée
     * {@code anonymise_le} — après quoi aucune administration ne la réécrit ni ne
     * la réactive. Idempotent ({@code COALESCE} garde le premier horodatage).
     *
     * <h3>{@code nom} reçoit un marqueur, PAS {@code NULL}</h3>
     *
     * La colonne {@code partenaire.nom} est {@code NOT NULL} (contrainte posée à
     * la création) et le DTO admin la lit comme une chaîne non nulle. Y écrire
     * {@code NULL} ferait ÉCHOUER l'UPDATE : l'effacement entier serait rejeté,
     * l'événement Kafka jamais acquitté, donc rejoué sans fin — la PII resterait
     * en base (échec ouvert RGPD). On écrit donc un marqueur neutre, non nominatif :
     * l'identité disparaît, la contrainte et le typage tiennent. Les coordonnées,
     * elles, sont nullables → {@code NULL}.
     *
     * @return le nombre de partenaires anonymisés (0 ou 1 : {@code auth_user_id} est unique).
     */
    @Modifying
    @Query("""
            UPDATE partenaire
               SET nom = '(anonymisé)',
                   contact_email = NULL,
                   contact_telephone = NULL,
                   actif = FALSE,
                   anonymise_le = COALESCE(anonymise_le, CURRENT_TIMESTAMP),
                   updated_at = CURRENT_TIMESTAMP
             WHERE auth_user_id = :subjectId
            """)
    Mono<Integer> anonymiserPour(String subjectId);
}
