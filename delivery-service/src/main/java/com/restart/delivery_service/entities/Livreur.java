package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.TypePrestation;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Un livreur : une personne qui exécute des missions.
 *
 * <p>Référence le compte auth ({@code authUserId}) sans dupliquer son identité :
 * delivery ne garde qu'un instantané de contact pour l'exploitation. Un livreur
 * de flotte interne a {@code typePrestation=INTERNAL_FLEET} et pas de
 * {@code partenaireId} ; un livreur d'un prestataire porte son {@code partenaireId}.
 * {@code chargeCourante}/{@code capaciteMax} servent la contrainte dure de
 * capacité du dispatch.
 */
@Getter
@Setter
@Table("livreur")
public class Livreur extends BaseEntity {

    @Column("auth_user_id")
    private String authUserId;

    private String nom;

    /** Prénom (le nom seul ne suffit pas à l'exploitation). */
    private String prenom;

    private String telephone;

    /** E-mail, facultatif. */
    private String email;

    /** Pièce d'identité enregistrée (numéro / référence). */
    @Column("piece_identite")
    private String pieceIdentite;

    /** Document téléversé de la pièce d'identité (documentId media-service). */
    @Column("piece_identite_ref")
    private String pieceIdentiteRef;

    /** Photo de profil (documentId media-service, ou URL héritée). */
    @Column("photo_profil")
    private String photoProfil;

    /** Permis de conduire — exigé si le véhicule affecté est une voiture. */
    private String permis;

    /** Document téléversé du permis (documentId media-service). */
    @Column("permis_ref")
    private String permisRef;

    /** Affinité boutique (commandes de cette boutique dirigées vers ce livreur). */
    @Column("boutique_id")
    private UUID boutiqueId;

    private Boolean actif = true;

    /** Bannissement : plus fort qu'une désactivation ; hors dispatch, marqué. */
    private Boolean banni = false;

    @Column("type_prestation")
    private TypePrestation typePrestation = TypePrestation.INTERNAL_FLEET;

    @Column("partenaire_id")
    private UUID partenaireId;

    /** Zone geo de rattachement (nullable). */
    @Column("zone_base_id")
    private UUID zoneBaseId;

    @Column("capacite_max")
    private Integer capaciteMax;

    @Column("charge_courante")
    private Integer chargeCourante = 0;

    @Column("vehicule_id")
    private UUID vehiculeId;

    /**
     * Horodatage d'effacement RGPD (nul tant que l'identité est intacte). Posé par
     * {@code anonymiserPour} ; une fois non nul, l'administration ne peut plus ni
     * réécrire ni réactiver ce livreur (les UPDATE sont gardés sur sa nullité).
     */
    @Column("anonymise_le")
    private java.time.LocalDateTime anonymiseLe;

    /**
     * Validation administrative (EN_ATTENTE à la création PARTENAIRE, VALIDE si créé
     * par l'admin). Un livreur non VALIDE est tenu hors dispatch. {@code motifRejet}
     * est rendu au partenaire ; {@code validePar}/{@code valideLe} tracent le geste.
     */
    @Column("statut_validation")
    private com.restart.delivery_service.enums.StatutValidation statutValidation =
            com.restart.delivery_service.enums.StatutValidation.EN_ATTENTE;

    @Column("motif_rejet")
    private String motifRejet;

    @Column("valide_par")
    private String validePar;

    @Column("valide_le")
    private java.time.LocalDateTime valideLe;
}
