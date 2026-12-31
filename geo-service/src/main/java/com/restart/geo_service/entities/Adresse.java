package com.restart.geo_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Adresse d'un utilisateur, GÉNÉRIQUE (tout pays).
 *
 * <p>Les valeurs des niveaux administratifs vivent dans {@code niveaux}, une
 * chaîne JSON {@code {"1":"Bamako","2":"..."}} (colonne TEXT) : elle s'adapte à
 * n'importe quelle hiérarchie de pays sans colonne dédiée. La (dé)sérialisation
 * JSON est faite par le service, pas par l'entité.
 */
@Getter
@Setter
@Table("adresse")
public class Adresse extends BaseEntity {

    @Column("auth_user_id")
    private String authUserId;

    @Column("pays_code")
    private String paysCode;

    /** JSON {position→valeur}. TEXT en base (mapping R2DBC trivial). */
    @Column("niveaux")
    private String niveaux;

    @Column("ligne")
    private String ligne;

    @Column("repere")
    private String repere;

    @Column("latitude")
    private Double latitude;

    @Column("longitude")
    private Double longitude;

    @Column("destinataire")
    private String destinataire;

    @Column("telephone")
    private String telephone;

    @Column("par_defaut")
    private Boolean parDefaut;
}
