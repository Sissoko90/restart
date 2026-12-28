package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.StatutLivraison;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface LivraisonRepository extends ReactiveCrudRepository<Livraison, UUID> {

    Mono<Livraison> findByCommandeId(UUID commandeId);

    Mono<Livraison> findByReferenceUnique(String referenceUnique);

    Flux<Livraison> findByAuthUserIdOrderByCreatedAtDesc(String authUserId);

    /**
     * Les missions ACTIVES d'un livreur (affectée, collectée, en livraison), pour
     * SON portail : les courses en cours sur lesquelles il peut encore agir. Les
     * états terminaux (livrée, close, échouée…) en sont exclus — l'historique est
     * une autre vue. Les plus récentes d'abord.
     */
    @Query("""
            SELECT * FROM delivery
             WHERE livreur_id = :livreurId
               AND statut IN ('AFFECTEE', 'COLLECTEE', 'EN_LIVRAISON')
             ORDER BY created_at DESC
            """)
    Flux<Livraison> missionsActivesDuLivreur(UUID livreurId);

    /**
     * Les identifiants de livreurs qui portent une mission ACTIVE en ce moment
     * (affectée, collectée, en livraison) — une ligne par mission. La console de
     * dispatch les agrège (comptage par livreur) pour cercler « occupé » celui qui
     * livre et « libre » celui qui ne livre pas. Un seul passage, pas de N+1.
     */
    @Query("""
            SELECT livreur_id FROM delivery
             WHERE livreur_id IS NOT NULL
               AND statut IN ('AFFECTEE', 'COLLECTEE', 'EN_LIVRAISON')
            """)
    Flux<UUID> livreursEnMission();

    Flux<Livraison> findByBoutiqueIdOrderByCreatedAtDesc(UUID boutiqueId);

    Flux<Livraison> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Flux<Livraison> findByStatutOrderByCreatedAtDesc(StatutLivraison statut, Pageable pageable);

    Mono<Long> countByStatut(StatutLivraison statut);

    /** Les missions d'un partenaire (portail partenaire), plus récentes d'abord. */
    Flux<Livraison> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId, Pageable pageable);

    /** Total des missions confiées à un partenaire (stats). */
    Mono<Long> countByPartenaireId(UUID partenaireId);

    /** Missions livrées d'un partenaire (stats). */
    Mono<Long> countByPartenaireIdAndStatut(UUID partenaireId, StatutLivraison statut);

    /** Missions en cours d'un partenaire : affectée, collectée, en livraison (stats). */
    @Query("""
            SELECT COUNT(*) FROM delivery
             WHERE partenaire_id = :partenaireId
               AND statut IN ('AFFECTEE', 'COLLECTEE', 'EN_LIVRAISON')
            """)
    Mono<Long> compterEnCoursDuPartenaire(UUID partenaireId);

    /**
     * La transition d'état, en UNE instruction conditionnelle. {@code WHERE
     * statut = :attendu} est le verrou optimiste : deux appels concurrents se
     * présentent avec le même état attendu, un seul le trouve encore ; le second
     * reçoit 0 ligne et sait que l'état a changé sous lui. L'horodatage de l'état
     * se pose DANS la même requête (jamais par une seconde écriture).
     *
     * <p>{@code @Modifying} n'est pas décoratif : sans lui, R2DBC traite la
     * requête comme une lecture, n'émet aucun compte de lignes, et le {@code Mono}
     * est vide — le {@code flatMap} aval n'est jamais appelé.
     *
     * @return 1 si la transition a eu lieu, 0 si l'état attendu n'était plus là.
     */
    @Modifying
    @Query("""
            UPDATE delivery
               SET statut = :vers,
                   updated_at = CURRENT_TIMESTAMP,
                   confirmee_le = CASE WHEN :vers = 'CONFIRMEE'
                        THEN COALESCE(confirmee_le, CURRENT_TIMESTAMP) ELSE confirmee_le END,
                   prete_le = CASE WHEN :vers = 'PRETE_RETRAIT'
                        THEN COALESCE(prete_le, CURRENT_TIMESTAMP) ELSE prete_le END,
                   affectee_le = CASE WHEN :vers = 'AFFECTEE'
                        THEN COALESCE(affectee_le, CURRENT_TIMESTAMP) ELSE affectee_le END,
                   collectee_le = CASE WHEN :vers = 'COLLECTEE'
                        THEN COALESCE(collectee_le, CURRENT_TIMESTAMP) ELSE collectee_le END,
                   en_livraison_le = CASE WHEN :vers = 'EN_LIVRAISON'
                        THEN COALESCE(en_livraison_le, CURRENT_TIMESTAMP) ELSE en_livraison_le END,
                   livree_le = CASE WHEN :vers = 'LIVREE'
                        THEN COALESCE(livree_le, CURRENT_TIMESTAMP) ELSE livree_le END,
                   cloturee_le = CASE WHEN :vers = 'CLOTUREE'
                        THEN COALESCE(cloturee_le, CURRENT_TIMESTAMP) ELSE cloturee_le END,
                   annulee_le = CASE WHEN :vers = 'ANNULEE'
                        THEN COALESCE(annulee_le, CURRENT_TIMESTAMP) ELSE annulee_le END,
                   echouee_le = CASE WHEN :vers = 'ECHOUEE'
                        THEN COALESCE(echouee_le, CURRENT_TIMESTAMP) ELSE echouee_le END,
                   retour_le = CASE WHEN :vers = 'RETOUR'
                        THEN COALESCE(retour_le, CURRENT_TIMESTAMP) ELSE retour_le END,
                   motif = COALESCE(:motif, motif)
             WHERE id = :id AND statut = :attendu
            """)
    Mono<Integer> changerStatut(UUID id, StatutLivraison attendu, StatutLivraison vers, String motif);

    /** Enregistre le devis (tarif client porté par order.paid, rémunération versionnée). */
    @Modifying
    @Query("""
            UPDATE delivery
               SET tarif_client = :tarifClient,
                   remuneration_partenaire = :remuneration,
                   version_regle_tarifaire = :versionRegle,
                   devise = :devise,
                   zone_id = :zoneId,
                   distance_estimee_m = :distanceM,
                   duree_estimee_s = :dureeS,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> enregistrerDevis(UUID id, Long tarifClient, Long remuneration,
                                   String versionRegle, String devise, UUID zoneId,
                                   Long distanceM, Long dureeS);

    /** Pose les ressources affectées (livreur/partenaire/véhicule). */
    @Modifying
    @Query("""
            UPDATE delivery
               SET livreur_id = :livreurId,
                   partenaire_id = :partenaireId,
                   vehicule_id = :vehiculeId,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> assignerRessources(UUID id, UUID livreurId, UUID partenaireId, UUID vehiculeId);

    /** Les missions prêtes à être dispatchées, les plus prioritaires d'abord. */
    @Query("""
            SELECT * FROM delivery
             WHERE statut = 'PRETE_RETRAIT'
             ORDER BY priorite DESC, created_at
             LIMIT :plafond
            """)
    Flux<Livraison> aDispatcher(int plafond);

    /**
     * Les missions dans la FENÊTRE DE SUIVI (affectée, collectée, en livraison) :
     * celles dont une position de livreur peut vivre. Alimente la carte « toutes
     * missions » de la console, qui situe d'un coup d'œil tout ce qui roule. Bornée
     * par {@code plafond} — un écran d'exploitation, pas un export exhaustif.
     */
    @Query("""
            SELECT * FROM delivery
             WHERE statut IN ('AFFECTEE', 'COLLECTEE', 'EN_LIVRAISON')
             ORDER BY priorite DESC, created_at
             LIMIT :plafond
            """)
    Flux<Livraison> missionsEnSuivi(int plafond);

    /**
     * Les missions en suivi confiées à UN partenaire : même fenêtre que
     * {@link #missionsEnSuivi(int)}, restreinte à ses livraisons, pour la carte
     * live de SON tableau de bord (IDOR — il ne voit que les siennes).
     */
    @Query("""
            SELECT * FROM delivery
             WHERE partenaire_id = :partenaireId
               AND statut IN ('AFFECTEE', 'COLLECTEE', 'EN_LIVRAISON')
             ORDER BY priorite DESC, created_at
             LIMIT :plafond
            """)
    Flux<Livraison> missionsEnSuiviDuPartenaire(UUID partenaireId, int plafond);

    /**
     * Les missions livrées dont le délai de clôture est écoulé. La clôture pose
     * la ligne de règlement : c'est le passage qui rend la mission PAYABLE, d'où
     * un balayage régulier plutôt qu'un geste manuel pour chaque mission.
     */
    @Query("""
            SELECT * FROM delivery
             WHERE statut = 'LIVREE' AND livree_le < :seuil
             ORDER BY livree_le
             LIMIT :plafond
            """)
    Flux<Livraison> aCloturer(java.time.LocalDateTime seuil, int plafond);

    /**
     * Efface (RGPD art. 17) les données personnelles de DESTINATION portées par
     * les missions d'un acheteur : nom du destinataire, téléphone, adresse fine
     * (commune, quartier, repère) et coordonnées exactes — tout ce qui localise ou
     * identifie la personne.
     *
     * <p>La LIGNE est CONSERVÉE, pas supprimée : une livraison est une écriture
     * liée à une commande (pièce de facturation, règlement du prestataire). On
     * garde {@code auth_user_id}, {@code dest_pays} et {@code dest_ville} (géographie
     * grossière, non identifiante) ; une fois l'identité effacée dans auth-service,
     * {@code auth_user_id} devient un jeton opaque qui ne renvoie à personne. Voir
     * {@link com.restart.commons.erasure.UserErasureRequestedEvent} (« effacer, ce
     * n'est pas supprimer la ligne »).
     *
     * <p>Idempotent : rejouer l'effacement ré-écrit des NULL déjà posés, sans effet.
     *
     * @return le nombre de missions anonymisées (registre de preuve).
     */
    @Modifying
    @Query("""
            UPDATE delivery
               SET dest_destinataire = NULL,
                   dest_telephone = NULL,
                   dest_adresse = NULL,
                   dest_commune = NULL,
                   dest_quartier = NULL,
                   dest_repere = NULL,
                   dest_latitude = NULL,
                   dest_longitude = NULL,
                   updated_at = CURRENT_TIMESTAMP
             WHERE auth_user_id = :subjectId
            """)
    Mono<Integer> anonymiserDestinationPour(String subjectId);
}
