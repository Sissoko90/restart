package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.OrigineLivraison;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.TypePrestation;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Une livraison : la mission d'acheminer UN colis d'une boutique à un
 * destinataire. Racine de l'agrégat.
 *
 * <h2>Les adresses sont des INSTANTANÉS</h2>
 *
 * Collecte (boutique) et destination sont copiées à la création, exactement
 * comme order fige l'adresse de livraison d'une commande. Le profil de la
 * boutique ou de l'acheteur changera ; cette mission doit continuer de dire d'OÙ
 * et vers OÙ elle allait. geo reste propriétaire de la géométrie : delivery n'en
 * garde qu'un point (lat/lng) et des numériques, jamais de contour.
 *
 * <h2>Quatre montants DISTINCTS</h2>
 *
 * {@code tarifClient} = le frais déjà payé par l'acheteur (calculé par geo au
 * checkout, porté par {@code order.paid}) — delivery ne recalcule PAS un prix
 * client divergent. {@code remunerationPartenaire} = ce que SanKadi doit au
 * livreur/partenaire (règle versionnée). Les deux ne se confondent pas, et ni
 * l'un ni l'autre n'est la commission de la marketplace.
 *
 * <h2>Le statut ne change que par la machine</h2>
 *
 * Jamais par un {@code setStatut()} libre : {@code MachineDeLivraison} émet un
 * {@code UPDATE ... WHERE statut=:attendu} (verrou optimiste) et écrit
 * l'historique dans la même transaction.
 */
@Getter
@Setter
@Table("delivery")
public class Livraison extends BaseEntity {

    /** Référence lisible et unique de la mission (p. ex. {@code LIV-2026-000123}). */
    @Column("reference_unique")
    private String referenceUnique;

    /**
     * La commande d'origine. UNIQUE : une commande payée produit au plus une
     * livraison (idempotence du déclencheur {@code order.paid}). Nullable pour
     * les origines futures sans commande.
     */
    @Column("commande_id")
    private UUID commandeId;

    private OrigineLivraison origine = OrigineLivraison.MARKETPLACE;

    @Column("type_prestation")
    private TypePrestation typePrestation = TypePrestation.INTERNAL_FLEET;

    /** Priorité de dispatch ; 0 = normale. */
    private Integer priorite = 0;

    @Column("auth_user_id")
    private String authUserId;

    @Column("boutique_id")
    private UUID boutiqueId;

    private StatutLivraison statut = StatutLivraison.CREEE;

    @Column("partenaire_id")
    private UUID partenaireId;

    @Column("livreur_id")
    private UUID livreurId;

    @Column("vehicule_id")
    private UUID vehiculeId;

    /* --- Instantané de COLLECTE (boutique) --- */

    @Column("collecte_pays")
    private String collectePays;

    @Column("collecte_ville")
    private String collecteVille;

    @Column("collecte_adresse")
    private String collecteAdresse;

    @Column("collecte_latitude")
    private Double collecteLatitude;

    @Column("collecte_longitude")
    private Double collecteLongitude;

    /* --- Instantané de DESTINATION --- */

    @Column("dest_destinataire")
    private String destDestinataire;

    @Column("dest_telephone")
    private String destTelephone;

    @Column("dest_pays")
    private String destPays;

    @Column("dest_ville")
    private String destVille;

    @Column("dest_adresse")
    private String destAdresse;

    @Column("dest_commune")
    private String destCommune;

    @Column("dest_quartier")
    private String destQuartier;

    @Column("dest_repere")
    private String destRepere;

    @Column("dest_latitude")
    private Double destLatitude;

    @Column("dest_longitude")
    private Double destLongitude;

    /* --- Estimation & tarif --- */

    /** Zone geo résolue à la création (nullable si hors zone connue). */
    @Column("zone_id")
    private UUID zoneId;

    @Column("distance_estimee_m")
    private Long distanceEstimeeM;

    @Column("duree_estimee_s")
    private Long dureeEstimeeS;

    /** Frais payé par l'acheteur, porté par {@code order.paid} : jamais recalculé ici. */
    @Column("tarif_client")
    private Long tarifClient;

    /** Dû au livreur/partenaire selon la règle versionnée. */
    @Column("remuneration_partenaire")
    private Long remunerationPartenaire;

    @Column("version_regle_tarifaire")
    private String versionRegleTarifaire;

    private String devise;

    /* --- Horodatages d'état (posés par la machine) --- */

    @Column("confirmee_le")
    private java.time.LocalDateTime confirmeeLe;

    @Column("prete_le")
    private java.time.LocalDateTime preteLe;

    @Column("affectee_le")
    private java.time.LocalDateTime affecteeLe;

    @Column("collectee_le")
    private java.time.LocalDateTime collecteeLe;

    @Column("en_livraison_le")
    private java.time.LocalDateTime enLivraisonLe;

    @Column("livree_le")
    private java.time.LocalDateTime livreeLe;

    @Column("cloturee_le")
    private java.time.LocalDateTime clotureeLe;

    @Column("annulee_le")
    private java.time.LocalDateTime annuleeLe;

    @Column("echouee_le")
    private java.time.LocalDateTime echoueeLe;

    @Column("retour_le")
    private java.time.LocalDateTime retourLe;

    /** Motif d'annulation / d'échec, libre. */
    private String motif;
}
