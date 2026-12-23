package com.restart.delivery_service.entities;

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
}
