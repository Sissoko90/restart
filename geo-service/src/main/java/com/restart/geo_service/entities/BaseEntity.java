package com.restart.geo_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Socle commun des entités R2DBC : identifiant (UUID textuel assigné par
 * l'application) et horodatages d'audit.
 *
 * <p>Implémente {@link Persistable} : avec un identifiant assigné, Spring Data
 * R2DBC ne peut pas deviner si l'entité est neuve et émettrait un {@code UPDATE}
 * pour un objet jamais inséré ({@code save()} silencieusement sans effet).
 * {@link #isNew()} lève l'ambiguïté via le drapeau transitoire {@code newEntity},
 * remis à faux après chaque lecture par {@code R2dbcAuditingConfig}.
 */
@Getter
@Setter
public abstract class BaseEntity implements Persistable<String>, Serializable {

    @Id
    private String id;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;

    @Transient
    private boolean newEntity = true;

    @Override
    public String getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    /** Marque l'entité comme déjà persistée (appelée après lecture). */
    public void markNotNew() {
        this.newEntity = false;
    }

    /** Génère l'identifiant si besoin et pose les horodatages d'audit. */
    public void prepareForSave() {
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }
}
