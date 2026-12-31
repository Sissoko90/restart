package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.StatutPartenaire;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Un prestataire de livraison tiers.
 *
 * <p>La rémunération se décrit par une PART ({@code partRemunerationPourcent}) OU
 * un FORFAIT ({@code forfait}), figée dans la règle versionnée au moment du
 * devis. {@code zonesCouvertes} est un JSON de références de zones geo (TEXT) :
 * la couverture est une contrainte dure du dispatch. L'intégration d'API (suivi,
 * webhooks) est différée en P4 — ici le partenaire est « géré » (offres internes).
 *
 * <h2>Adhésion (V3)</h2>
 *
 * Un partenaire naît d'une demande d'un compte connecté : {@code authUserId} est
 * le demandeur (et la clé du portail), {@code statut} son cycle d'adhésion
 * ({@link StatutPartenaire}). {@code actif} reste la disponibilité
 * opérationnelle : une demande {@code EN_ATTENTE} a {@code actif = FALSE} et ne
 * reçoit donc aucune offre. {@code anonymiseLe} garde l'effacement RGPD, comme le
 * livreur.
 */
@Getter
@Setter
@Table("partenaire")
public class Partenaire extends BaseEntity {

    private String nom;

    private Boolean actif = true;

    @Column("contact_email")
    private String contactEmail;

    @Column("contact_telephone")
    private String contactTelephone;

    /** JSON : liste de références de zones geo couvertes. Nullable = partout. */
    @Column("zones_couvertes")
    private String zonesCouvertes;

    @Column("part_remuneration_pourcent")
    private java.math.BigDecimal partRemunerationPourcent;

    private Long forfait;

    /** Le compte auth demandeur (sub du jeton). Clé du portail partenaire. */
    @Column("auth_user_id")
    private String authUserId;

    @Column("statut")
    private StatutPartenaire statut = StatutPartenaire.EN_ATTENTE;

    /** Motif de refus rédigé par l'admin, rendu au demandeur. */
    @Column("motif_refus")
    private String motifRefus;

    @Column("decide_le")
    private java.time.LocalDateTime decideLe;

    /** Identifiant de l'admin qui a tranché la demande. */
    @Column("decide_par")
    private String decidePar;

    /** Horodatage d'effacement RGPD (nul tant que l'identité est intacte). */
    @Column("anonymise_le")
    private java.time.LocalDateTime anonymiseLe;

    /**
     * Version des conditions du partenariat acceptée au dépôt de la demande
     * (preuve, comme la boutique). Nul pour les partenaires antérieurs au
     * consentement. Alignée sur {@code AdhesionPartenaireService.VERSION_CONDITIONS}.
     */
    @Column("conditions_version")
    private String conditionsVersion;

    /** Horodatage de l'acceptation des conditions (preuve). */
    @Column("conditions_acceptees_le")
    private java.time.LocalDateTime conditionsAccepteesLe;
}
