package com.restart.geo_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Un niveau de la hiérarchie administrative d'un pays, ordonné.
 *
 * <p>C'est cette table qui rend le modèle générique : Mali = Région/Cercle/
 * Commune/Quartier ; Sénégal = Région/Département/Commune ; etc. Lue par le front
 * pour composer le formulaire d'adresse, et par la validation (niveaux
 * obligatoires).
 */
@Getter
@Setter
@Table("pays_niveau")
public class PaysNiveau extends BaseEntity {

    @Column("pays_code")
    private String paysCode;

    @Column("position")
    private Integer position; // 1 = le plus large

    @Column("libelle")
    private String libelle;

    @Column("obligatoire")
    private Boolean obligatoire;
}
