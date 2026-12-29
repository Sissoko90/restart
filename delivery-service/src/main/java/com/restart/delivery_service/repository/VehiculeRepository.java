package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Vehicule;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface VehiculeRepository extends ReactiveCrudRepository<Vehicule, UUID> {

    Flux<Vehicule> findByLivreurId(UUID livreurId);

    /** Tous les véhicules, page par page (plus récents d'abord). */
    Flux<Vehicule> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Les véhicules d'un livreur, page par page (plus récents d'abord). */
    Flux<Vehicule> findByLivreurIdOrderByCreatedAtDesc(UUID livreurId, Pageable pageable);

    /** Les véhicules d'un partenaire (son portail), plus récents d'abord. */
    Flux<Vehicule> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId);

    /**
     * Met à jour un véhicule en une écriture ciblée (jamais de read-modify-save,
     * qui perdrait une écriture concurrente faute de verrou). {@code partenaire_id}
     * n'est pas touché : il est posé à la création.
     *
     * @return le nombre de lignes modifiées (0 = introuvable, 1 = fait).
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET numero = :numero,
                   type = :type,
                   immatriculation = :immatriculation,
                   capacite_poids_grammes = :capacitePoidsGrammes,
                   couleur = :couleur,
                   photo_ref = :photoRef,
                   carte_grise = :carteGrise,
                   carte_grise_ref = :carteGriseRef,
                   vignette = :vignette,
                   vignette_ref = :vignetteRef,
                   stationnement = :stationnement,
                   stationnement_ref = :stationnementRef,
                   livreur_id = :livreurId,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> majExploitation(UUID id, String numero, String type, String immatriculation,
                                  Integer capacitePoidsGrammes, String couleur, String photoRef,
                                  String carteGrise, String carteGriseRef, String vignette,
                                  String vignetteRef, String stationnement, String stationnementRef,
                                  UUID livreurId);

    /** Le numéro de flotte est-il déjà pris ? (contrôle amont, message clair). */
    Mono<Boolean> existsByNumero(String numero);

    /**
     * Signale une PANNE (ou lève une panne vers un autre état). Pose {@code etat} et
     * aligne {@code actif} : seul {@code ACTIF} laisse un véhicule candidat au
     * dispatch. Ne touche pas {@code suspendu_par_admin} — une panne est un fait
     * d'exploitation, pas une sanction administrative.
     *
     * @return le nombre de lignes modifiées (0 = introuvable, 1 = fait).
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET etat = :etat,
                   actif = :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> definirEtat(UUID id, String etat, boolean actif);

    /**
     * Recherche paginée, filtres facultatifs (tout nul = tous). UN SEUL terme
     * {@code q} (sous-chaîne insensible à la casse) couvre le numéro de flotte,
     * l'immatriculation, la couleur et le type — une seule barre de recherche à
     * l'écran, comme « Comptes et rôles ». {@code livreurId} et {@code etat}, quand
     * fournis, restent des filtres exacts.
     */
    @Query("""
            SELECT * FROM vehicule
             WHERE (:livreurId IS NULL OR livreur_id = :livreurId)
               AND (:etat IS NULL OR etat = :etat)
               AND (:q IS NULL
                    OR LOWER(COALESCE(numero, '')) LIKE LOWER('%' || :q || '%')
                    OR LOWER(COALESCE(immatriculation, '')) LIKE LOWER('%' || :q || '%')
                    OR LOWER(COALESCE(couleur, '')) LIKE LOWER('%' || :q || '%')
                    OR LOWER(COALESCE(type, '')) LIKE LOWER('%' || :q || '%'))
             ORDER BY created_at DESC
             LIMIT :limit OFFSET :offset
            """)
    Flux<Vehicule> rechercher(UUID livreurId, String etat, String q, int limit, int offset);

    /** Combien de MISSIONS référencent ce véhicule (clé étrangère delivery.vehicule_id). */
    @Query("SELECT COUNT(*) FROM delivery WHERE vehicule_id = :id")
    Mono<Long> comptageMissions(UUID id);

    /** Combien de LIVREURS pointent ce véhicule (pas de FK imposée côté livreur). */
    @Query("SELECT COUNT(*) FROM livreur WHERE vehicule_id = :id")
    Mono<Long> comptageLivreurs(UUID id);

    /**
     * (Dés)activation ADMINISTRATIVE d'un véhicule. Pose {@code suspendu_par_admin}
     * à l'inverse de {@code actif} (désactiver = suspendre, réactiver = lever). Ce
     * marqueur n'est écrit QUE par ce chemin admin : une suspension admin n'est pas
     * contournable depuis le portail partenaire (voir {@link #definirActifDuPartenaire}).
     *
     * <p>FAIL-CLOSED : on ne RÉACTIVE jamais un véhicule au type hors liste fermée
     * (sentinel 'INCONNU' posé par V19, ou donnée héritée) — l'admin doit d'abord lui
     * attribuer un type valide via {@code modifierVehicule} (qui rejoue l'invariant
     * permis↔voiture). La désactivation, elle, reste toujours permise.
     *
     * @return le nombre de lignes modifiées (0 = introuvable ou réactivation refusée,
     *         1 = fait).
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET actif = :actif,
                   suspendu_par_admin = NOT :actif,
                   etat = CASE WHEN :actif THEN 'ACTIF' ELSE 'INACTIF' END,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND (:actif = FALSE OR type IN ('VELO', 'MOTO', 'VOITURE', 'CAMIONNETTE'))
            """)
    Mono<Integer> definirActif(UUID id, boolean actif);

    /**
     * Variante PORTÉE PARTENAIRE de {@link #majExploitation}. Le périmètre
     * ({@code partenaire_id = :partenaireId}) est imposé DANS la requête : un
     * partenaire ne modifie que SES véhicules, sans fenêtre entre contrôle et
     * écriture. Zéro ligne = pas le sien → 404 opaque.
     *
     * <h3>Une modification matérielle REMET en attente de validation</h3>
     *
     * Un partenaire ne doit pas pouvoir faire valider un véhicule puis en changer
     * le type, la plaque, la capacité ou les pièces jointes (carte grise, vignette,
     * stationnement) en gardant l'approbation : ce serait une validation périmée.
     * Dès qu'un de ces champs CHANGE réellement ({@code IS DISTINCT FROM}, les
     * références de colonne dans un {@code SET} PostgreSQL valant l'ANCIENNE ligne),
     * on repasse {@code statut_validation = 'EN_ATTENTE'} et on efface la trace de
     * validation (motif, auteur, instant) : l'admin recontrôle. Une édition qui ne
     * touche que le rattachement livreur ne déclenche pas de recontrôle — les
     * pièces du véhicule n'ont pas bougé.
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET type = :type,
                   immatriculation = :immatriculation,
                   capacite_poids_grammes = :capacitePoidsGrammes,
                   carte_grise_ref = :carteGriseRef,
                   vignette_ref = :vignetteRef,
                   stationnement_ref = :stationnementRef,
                   livreur_id = :livreurId,
                   statut_validation = CASE
                       WHEN type IS DISTINCT FROM :type
                         OR immatriculation IS DISTINCT FROM :immatriculation
                         OR capacite_poids_grammes IS DISTINCT FROM :capacitePoidsGrammes
                         OR carte_grise_ref IS DISTINCT FROM :carteGriseRef
                         OR vignette_ref IS DISTINCT FROM :vignetteRef
                         OR stationnement_ref IS DISTINCT FROM :stationnementRef
                       THEN 'EN_ATTENTE' ELSE statut_validation END,
                   motif_rejet = CASE
                       WHEN type IS DISTINCT FROM :type
                         OR immatriculation IS DISTINCT FROM :immatriculation
                         OR capacite_poids_grammes IS DISTINCT FROM :capacitePoidsGrammes
                         OR carte_grise_ref IS DISTINCT FROM :carteGriseRef
                         OR vignette_ref IS DISTINCT FROM :vignetteRef
                         OR stationnement_ref IS DISTINCT FROM :stationnementRef
                       THEN NULL ELSE motif_rejet END,
                   valide_par = CASE
                       WHEN type IS DISTINCT FROM :type
                         OR immatriculation IS DISTINCT FROM :immatriculation
                         OR capacite_poids_grammes IS DISTINCT FROM :capacitePoidsGrammes
                         OR carte_grise_ref IS DISTINCT FROM :carteGriseRef
                         OR vignette_ref IS DISTINCT FROM :vignetteRef
                         OR stationnement_ref IS DISTINCT FROM :stationnementRef
                       THEN NULL ELSE valide_par END,
                   valide_le = CASE
                       WHEN type IS DISTINCT FROM :type
                         OR immatriculation IS DISTINCT FROM :immatriculation
                         OR capacite_poids_grammes IS DISTINCT FROM :capacitePoidsGrammes
                         OR carte_grise_ref IS DISTINCT FROM :carteGriseRef
                         OR vignette_ref IS DISTINCT FROM :vignetteRef
                         OR stationnement_ref IS DISTINCT FROM :stationnementRef
                       THEN NULL ELSE valide_le END,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
            """)
    Mono<Integer> majExploitationDuPartenaire(UUID id, UUID partenaireId, String type,
                                              String immatriculation,
                                              Integer capacitePoidsGrammes,
                                              String carteGriseRef, String vignetteRef,
                                              String stationnementRef, UUID livreurId);

    /**
     * (Dés)active un véhicule depuis le PORTAIL PARTENAIRE (périmètre imposé). C'est
     * un interrupteur d'EXPLOITATION : il n'écrit jamais {@code suspendu_par_admin}
     * et ne réactive pas ({@code :actif = TRUE}) un véhicule suspendu par un admin
     * NI un véhicule au type hors liste fermée (sentinel 'INCONNU' / donnée héritée)
     * ({@code 0} ligne → 404 opaque). La désactivation reste toujours permise.
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET actif = :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
               AND (:actif = FALSE OR suspendu_par_admin = FALSE)
               AND (:actif = FALSE OR type IN ('VELO', 'MOTO', 'VOITURE', 'CAMIONNETTE'))
            """)
    Mono<Integer> definirActifDuPartenaire(UUID id, UUID partenaireId, boolean actif);

    /** Les véhicules EN ATTENTE de validation admin (pièces à contrôler). */
    @Query("""
            SELECT * FROM vehicule
             WHERE statut_validation = 'EN_ATTENTE'
             ORDER BY created_at
            """)
    Flux<com.restart.delivery_service.entities.Vehicule> enAttenteDeValidation();

    /**
     * Valide un véhicule (admin) : passe VALIDE, efface le motif, trace l'auteur.
     *
     * <h3>L'approbation est liée à la RÉVISION vue</h3>
     *
     * On n'approuve que si la fiche est TOUJOURS {@code EN_ATTENTE} ET n'a pas
     * changé depuis que l'admin l'a consultée ({@code updated_at = :revisionVue}).
     * Sans ce verrou, un partenaire pourrait remplacer type/plaque/pièces pendant
     * la revue (l'édition repasse EN_ATTENTE mais garde l'id) et faire approuver du
     * contenu jamais vu (TOCTOU). Zéro ligne = introuvable, déjà traité, ou fiche
     * modifiée entre-temps → l'appelant rend 409 et l'admin recharge.
     */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET statut_validation = 'VALIDE',
                   motif_rejet = NULL,
                   valide_par = :admin,
                   valide_le = CURRENT_TIMESTAMP,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND statut_validation = 'EN_ATTENTE'
               AND updated_at = :revisionVue
            """)
    Mono<Integer> validerVehicule(UUID id, String admin, java.time.LocalDateTime revisionVue);

    /** Rejette un véhicule (admin) avec un motif ; même verrou de révision que la validation. */
    @Modifying
    @Query("""
            UPDATE vehicule
               SET statut_validation = 'REJETE',
                   motif_rejet = :motif,
                   valide_par = :admin,
                   valide_le = CURRENT_TIMESTAMP,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND statut_validation = 'EN_ATTENTE'
               AND updated_at = :revisionVue
            """)
    Mono<Integer> rejeterVehicule(UUID id, String admin, String motif,
                                  java.time.LocalDateTime revisionVue);
}
