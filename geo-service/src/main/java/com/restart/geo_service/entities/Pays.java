package com.restart.geo_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Un pays OUVERT sur la plateforme (clé naturelle : code ISO-3166-1 alpha-2).
 *
 * <p>Modèle panafricain, data-driven : ouvrir un pays = insérer cette ligne +
 * ses {@link PaysNiveau}. Aucun pays codé en dur. {@code code} étant assigné,
 * l'entité implémente {@link Persistable} pour que R2DBC distingue insertion et
 * mise à jour.
 */
@Getter
@Setter
@Table("pays")
public class Pays implements Persistable<String>, Serializable {

    @Id
    @Column("code")
    private String code; // ML, SN, CI, NG...

    @Column("nom")
    private String nom;

    @Column("actif")
    private Boolean actif;

    @Column("indicatif_tel")
    private String indicatifTel;

    @Column("devise")
    private String devise;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;

    @Transient
    private boolean newEntity = true;

    @Override
    public String getId() {
        return code;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    public void markNotNew() {
        this.newEntity = false;
    }

    public void prepareForSave() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }
}
