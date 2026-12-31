package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.EtatVehicule;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Un véhicule : le moyen d'un livreur.
 *
 * <p>{@code type} est une chaîne libre contrôlée par l'applicatif
 * ({@code VELO}, {@code MOTO}, {@code VOITURE}, {@code CAMIONNETTE}) plutôt qu'un
 * enum figé : la flotte réelle varie par pays, et une liste fermée obligerait
 * une migration à chaque ajout. {@code capacitePoidsGrammes} sert la contrainte
 * dure de compatibilité colis/véhicule.
 */
@Getter
@Setter
@Table("vehicule")
public class Vehicule extends BaseEntity {

    @Column("livreur_id")
    private UUID livreurId;

    @Column("partenaire_id")
    private UUID partenaireId;

    /** Le numéro de flotte, UNIQUE (« chiffre unique »), libéré à la suppression. */
    private String numero;

    private String type;

    private String immatriculation;

    @Column("capacite_poids_grammes")
    private Integer capacitePoidsGrammes;

    /** Couleur, pour distinguer deux véhicules de même type sur le terrain. */
    private String couleur;

    /** Photo du véhicule (URL ou référence média) ; nul = illustration du type. */
    @Column("photo_ref")
    private String photoRef;

    /** Le numéro de carte grise (certificat d'immatriculation), tel qu'enregistré. */
    @Column("carte_grise")
    private String carteGrise;

    /** Document téléversé de la carte grise (documentId media-service). */
    @Column("carte_grise_ref")
    private String carteGriseRef;

    /** Le numéro de vignette (fiscale / de stationnement) en cours. */
    private String vignette;

    /** Document téléversé de la vignette (documentId media-service). */
    @Column("vignette_ref")
    private String vignetteRef;

    /** Où le véhicule est garé / rattaché (dépôt, zone) — référence / numéro. */
    private String stationnement;

    /** Document téléversé de l'autorisation de stationnement (documentId media-service). */
    @Column("stationnement_ref")
    private String stationnementRef;

    /**
     * L'interrupteur du DISPATCH : seul un véhicule actif est candidat. Reste la
     * porte opérationnelle même avec {@link #etat} — INACTIF comme PANNE le posent
     * à {@code FALSE}.
     */
    private Boolean actif = true;

    /** L'état d'exploitation lisible : ACTIF | INACTIF | PANNE (voir {@link EtatVehicule}). */
    private EtatVehicule etat = EtatVehicule.ACTIF;

    /**
     * Validation administrative (EN_ATTENTE à la création PARTENAIRE, VALIDE si créé
     * par l'admin). Un véhicule non VALIDE est tenu hors dispatch. {@code motifRejet}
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
