package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Livreur;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface LivreurRepository extends ReactiveCrudRepository<Livreur, UUID> {

    Mono<Livreur> findByAuthUserId(String authUserId);

    /** Un compte n'est rattaché qu'à UN livreur : garde l'unicité à la création. */
    Mono<Boolean> existsByAuthUserId(String authUserId);

    /** La flotte, page par page (plus récents d'abord). */
    Flux<Livreur> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** La flotte filtrée par activité (actifs seuls, ou désactivés seuls). */
    Flux<Livreur> findByActifOrderByCreatedAtDesc(boolean actif, Pageable pageable);

    /** Les livreurs rattachés à un partenaire (son portail), plus récents d'abord. */
    Flux<Livreur> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId);

    /** Nombre de livreurs rattachés à un partenaire (stats). */
    Mono<Long> countByPartenaireId(UUID partenaireId);

    /**
     * Candidats au dispatch : actifs, VALIDÉS par l'admin, et pas au-delà de leur
     * capacité. Un livreur EN_ATTENTE/REJETE (pièces non validées) ne roule pas,
     * même actif — on ne dispatche pas du non vérifié.
     */
    @Query("""
            SELECT * FROM livreur
             WHERE actif = TRUE
               AND statut_validation = 'VALIDE'
               AND type_prestation = :typePrestation
               AND (capacite_max IS NULL OR charge_courante < capacite_max)
            """)
    Flux<Livreur> candidats(String typePrestation);

    /**
     * Tous les livreurs ACTIFS et non anonymisés, pour la carte de la console de
     * dispatch (flotte interne ET partenaires confondus — le dispatcheur les voit
     * tous). Pas de filtre de capacité : un livreur saturé reste affiché, cerclé
     * « occupé ». Bornée au raisonnable par l'appelant.
     */
    @Query("""
            SELECT * FROM livreur
             WHERE actif = TRUE
               AND statut_validation = 'VALIDE'
               AND anonymise_le IS NULL
             ORDER BY nom, prenom
            """)
    Flux<Livreur> actifsPourCarte();

    /** Ajuste la charge courante (contrainte dure de capacité du dispatch). */
    @Modifying
    @Query("""
            UPDATE livreur
               SET charge_courante = GREATEST(0, charge_courante + :delta),
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """)
    Mono<Integer> ajusterCharge(UUID id, int delta);

    /**
     * Met à jour les champs d'exploitation d'un livreur en UNE écriture ciblée
     * (jamais de read-modify-save : voir {@code FleetService}). N'écrit ni le
     * compte ({@code auth_user_id}, posé à la création), ni la charge courante
     * (gérée par {@link #ajusterCharge(UUID, int)}).
     *
     * <h3>Gardé sur {@code anonymise_le IS NULL}</h3>
     *
     * Un livreur dont l'identité a été effacée (RGPD) n'est plus modifiable :
     * la condition empêche qu'un nom ou un téléphone soit réécrit sur une ligne
     * anonymisée. {@code 0} ligne touchée = soit introuvable, soit effacée —
     * c'est l'appelant qui tranche en relisant.
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET nom = :nom,
                   prenom = :prenom,
                   telephone = :telephone,
                   email = :email,
                   piece_identite = :pieceIdentite,
                   piece_identite_ref = :pieceIdentiteRef,
                   photo_profil = :photoProfil,
                   permis = :permis,
                   permis_ref = :permisRef,
                   type_prestation = :typePrestation,
                   partenaire_id = :partenaireId,
                   zone_base_id = :zoneBaseId,
                   boutique_id = :boutiqueId,
                   capacite_max = :capaciteMax,
                   vehicule_id = :vehiculeId,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
            """)
    Mono<Integer> majExploitation(UUID id, String nom, String prenom, String telephone,
                                  String email, String pieceIdentite, String pieceIdentiteRef,
                                  String photoProfil, String permis, String permisRef,
                                  String typePrestation, UUID partenaireId,
                                  UUID zoneBaseId, UUID boutiqueId, Integer capaciteMax,
                                  UUID vehiculeId);

    /**
     * (Dés)activation ADMINISTRATIVE d'un livreur. Gardée sur
     * {@code anonymise_le IS NULL} : un compte effacé ne se réactive pas.
     *
     * <h3>La décision admin est autoritaire</h3>
     *
     * Elle pose {@code suspendu_par_admin} à l'inverse de {@code actif} :
     * désactiver = suspendre (marqueur à TRUE), réactiver = lever (FALSE). Ce
     * marqueur n'est écrit QUE par ce chemin admin ; le portail partenaire ne peut
     * ni le lire ni l'effacer, si bien qu'une suspension admin n'est pas
     * contournable depuis le libre-service (voir {@link #definirActifDuPartenaire}).
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET actif = :actif,
                   suspendu_par_admin = NOT :actif,
                   banni = (banni AND NOT :actif),
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
            """)
    Mono<Integer> definirActif(UUID id, boolean actif);

    /**
     * BANNIT un livreur : plus fort qu'une désactivation. Pose {@code banni} et
     * {@code suspendu_par_admin}, retire du dispatch ({@code actif = FALSE}). Un
     * banni ne se relève que par une réactivation admin explicite (voir
     * {@link #definirActif(UUID, boolean)} qui lève le ban quand {@code actif = TRUE}).
     * Gardé sur {@code anonymise_le IS NULL}.
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET banni = TRUE,
                   actif = FALSE,
                   suspendu_par_admin = TRUE,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
            """)
    Mono<Integer> bannir(UUID id);

    /**
     * Recherche paginée, filtres facultatifs (tout nul = tous). UN SEUL terme de
     * recherche {@code q} (sous-chaîne insensible à la casse) couvre à la fois le
     * nom, le prénom, le téléphone et l'e-mail — une seule barre de recherche à
     * l'écran, comme « Comptes et rôles ». {@code actif} et {@code banni}, quand
     * fournis, filtrent l'état. Les lignes anonymisées (RGPD) sont exclues — elles
     * n'ont plus d'identité à présenter.
     */
    @Query("""
            SELECT * FROM livreur
             WHERE anonymise_le IS NULL
               AND (:actif IS NULL OR actif = :actif)
               AND (:banni IS NULL OR banni = :banni)
               AND (:q IS NULL
                    OR LOWER(COALESCE(nom, '')) LIKE LOWER('%' || :q || '%')
                    OR LOWER(COALESCE(prenom, '')) LIKE LOWER('%' || :q || '%')
                    OR COALESCE(telephone, '') LIKE '%' || :q || '%'
                    OR LOWER(COALESCE(email, '')) LIKE LOWER('%' || :q || '%'))
             ORDER BY created_at DESC
             LIMIT :limit OFFSET :offset
            """)
    Flux<Livreur> rechercher(String q, Boolean actif, Boolean banni, int limit, int offset);

    /** Combien de MISSIONS référencent ce livreur (delivery.livreur_id). */
    @Query("SELECT COUNT(*) FROM delivery WHERE livreur_id = :id")
    Mono<Long> comptageMissionsLivreur(UUID id);

    /**
     * Combien d'AUTRES livreurs (non anonymisés) tiennent déjà ce véhicule. Garde
     * l'unicité « un véhicule → un seul livreur » : à la création {@code exclureId}
     * est nul (on compte tous les porteurs), à la modification il vaut l'id du
     * livreur édité (on ne se compte pas soi-même). {@code > 0} = véhicule déjà pris.
     */
    @Query("""
            SELECT COUNT(*) FROM livreur
             WHERE vehicule_id = :vehiculeId
               AND anonymise_le IS NULL
               AND (:exclureId IS NULL OR id <> :exclureId)
            """)
    Mono<Long> comptageAutresLivreursSurVehicule(UUID vehiculeId, UUID exclureId);

    /**
     * Combien de livreurs (non anonymisés) conduisent ce véhicule SANS permis
     * enregistré. Sert l'invariant permis↔voiture côté VÉHICULE : si un véhicule
     * devient une voiture, aucun de ses conducteurs ne doit être sans permis.
     * {@code > 0} = au moins un conducteur sans permis.
     */
    @Query("""
            SELECT COUNT(*) FROM livreur
             WHERE vehicule_id = :vehiculeId
               AND anonymise_le IS NULL
               AND (permis IS NULL OR permis !~ '[^[:space:]]')
            """)
    Mono<Long> comptageConducteursSansPermis(UUID vehiculeId);

    /** Les livreurs EN ATTENTE de validation admin (pièces à contrôler). */
    @Query("""
            SELECT * FROM livreur
             WHERE statut_validation = 'EN_ATTENTE'
               AND anonymise_le IS NULL
             ORDER BY created_at
            """)
    Flux<Livreur> enAttenteDeValidation();

    /**
     * Valide un livreur (admin) : passe VALIDE, efface un éventuel motif de rejet,
     * trace l'auteur et l'instant. Gardé sur {@code anonymise_le IS NULL}.
     *
     * <h3>L'approbation est liée à la RÉVISION vue</h3>
     *
     * On n'approuve que si la fiche est TOUJOURS {@code EN_ATTENTE} ET inchangée
     * depuis la consultation de l'admin ({@code updated_at = :revisionVue}) : un
     * partenaire ne doit pas pouvoir changer l'identité (nom/prénom, ce qui repasse
     * EN_ATTENTE) pendant la revue et faire approuver une identité jamais vue
     * (TOCTOU). Zéro ligne = introuvable, anonymisé, déjà traité, ou modifié
     * entre-temps → l'appelant rend 409 et l'admin recharge.
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET statut_validation = 'VALIDE',
                   motif_rejet = NULL,
                   valide_par = :admin,
                   valide_le = CURRENT_TIMESTAMP,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
               AND statut_validation = 'EN_ATTENTE'
               AND updated_at = :revisionVue
            """)
    Mono<Integer> validerLivreur(UUID id, String admin, java.time.LocalDateTime revisionVue);

    /** Rejette un livreur (admin) avec un motif ; même verrou de révision que la validation. */
    @Modifying
    @Query("""
            UPDATE livreur
               SET statut_validation = 'REJETE',
                   motif_rejet = :motif,
                   valide_par = :admin,
                   valide_le = CURRENT_TIMESTAMP,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND anonymise_le IS NULL
               AND statut_validation = 'EN_ATTENTE'
               AND updated_at = :revisionVue
            """)
    Mono<Integer> rejeterLivreur(UUID id, String admin, String motif,
                                 java.time.LocalDateTime revisionVue);

    /**
     * Variante PORTÉE PARTENAIRE de {@link #majExploitation}. Le périmètre est
     * imposé DANS la requête ({@code partenaire_id = :partenaireId}) : un
     * partenaire ne modifie que SES livreurs, sans fenêtre entre un contrôle et
     * l'écriture (IDOR-safe atomique). {@code type_prestation} n'est PAS touché —
     * il reste {@code PARTNER_MANAGED}, un partenaire ne peut pas le changer. Zéro
     * ligne = pas le sien (ou effacé) → 404 opaque.
     *
     * <h3>Un changement d'identité REMET en attente de validation</h3>
     *
     * Les pièces (identité, permis) validées par l'admin le sont pour une personne
     * NOMMÉE. Si le partenaire change le nom ou le prénom d'un livreur déjà validé,
     * on ne garde pas l'approbation : on repasse {@code statut_validation =
     * 'EN_ATTENTE'} et on efface la trace de validation ({@code IS DISTINCT FROM}
     * compare à l'ANCIENNE valeur de colonne, en PostgreSQL). Une édition qui ne
     * touche que le contact, la zone, la capacité ou le véhicule ne déclenche pas de
     * recontrôle. Le partenaire ne peut PAS éditer les pièces elles-mêmes par ce
     * chemin (colonnes non touchées) ni le {@code type_prestation}.
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET nom = :nom,
                   prenom = :prenom,
                   telephone = :telephone,
                   email = :email,
                   zone_base_id = :zoneBaseId,
                   capacite_max = :capaciteMax,
                   vehicule_id = :vehiculeId,
                   statut_validation = CASE
                       WHEN nom IS DISTINCT FROM :nom OR prenom IS DISTINCT FROM :prenom
                       THEN 'EN_ATTENTE' ELSE statut_validation END,
                   motif_rejet = CASE
                       WHEN nom IS DISTINCT FROM :nom OR prenom IS DISTINCT FROM :prenom
                       THEN NULL ELSE motif_rejet END,
                   valide_par = CASE
                       WHEN nom IS DISTINCT FROM :nom OR prenom IS DISTINCT FROM :prenom
                       THEN NULL ELSE valide_par END,
                   valide_le = CASE
                       WHEN nom IS DISTINCT FROM :nom OR prenom IS DISTINCT FROM :prenom
                       THEN NULL ELSE valide_le END,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
               AND anonymise_le IS NULL
            """)
    Mono<Integer> majExploitationDuPartenaire(UUID id, UUID partenaireId, String nom,
                                              String prenom, String telephone, String email,
                                              UUID zoneBaseId, Integer capaciteMax, UUID vehiculeId);

    /**
     * (Dés)active un livreur depuis le PORTAIL PARTENAIRE. Périmètre imposé dans la
     * requête ({@code partenaire_id = :partenaireId}). C'est un interrupteur
     * d'EXPLOITATION : il n'écrit jamais {@code suspendu_par_admin}.
     *
     * <h3>Une suspension admin n'est pas contournable</h3>
     *
     * La réactivation ({@code :actif = TRUE}) n'aboutit que si le livreur n'est pas
     * suspendu par un admin ({@code suspendu_par_admin = FALSE}) : sinon {@code 0}
     * ligne → 404 opaque. La désactivation reste toujours permise. Zéro ligne =
     * pas le sien, effacé, ou suspendu par l'admin.
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET actif = :actif,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
               AND anonymise_le IS NULL
               AND (:actif = FALSE OR suspendu_par_admin = FALSE)
            """)
    Mono<Integer> definirActifDuPartenaire(UUID id, UUID partenaireId, boolean actif);

    /**
     * Efface (RGPD art. 17) l'identité d'un livreur : TOUTES ses données
     * personnelles — nom, prénom, téléphone, e-mail, pièce d'identité (numéro ET
     * référence média), photo de profil, permis (numéro ET référence média).
     * N'oublier aucune colonne : les champs de fiche ajoutés en V12/V13 sont de
     * la PII au même titre que le nom ; les omettre laisserait l'identité
     * reconstituable après un effacement. La ligne est CONSERVÉE — elle est
     * référencée par des missions et des lignes de
     * règlement (écritures à conserver) — mais passée {@code actif = FALSE} : un
     * livreur sans compte ne doit plus être proposé au dispatch (voir
     * {@link #candidats(String)}, qui filtre {@code actif = TRUE}). Même principe
     * qu'une boutique anonymisée passée SUSPENDUE dans market-service.
     *
     * <p>{@code auth_user_id} reste en place : jeton opaque une fois l'identité
     * effacée dans auth-service. Idempotent.
     *
     * @return le nombre de livreurs anonymisés (0 ou 1 : {@code auth_user_id} est unique).
     */
    @Modifying
    @Query("""
            UPDATE livreur
               SET nom = NULL,
                   prenom = NULL,
                   telephone = NULL,
                   email = NULL,
                   piece_identite = NULL,
                   piece_identite_ref = NULL,
                   photo_profil = NULL,
                   permis = NULL,
                   permis_ref = NULL,
                   motif_rejet = NULL,
                   actif = FALSE,
                   anonymise_le = COALESCE(anonymise_le, CURRENT_TIMESTAMP),
                   updated_at = CURRENT_TIMESTAMP
             WHERE auth_user_id = :subjectId
            """)
    Mono<Integer> anonymiserPour(String subjectId);
}
