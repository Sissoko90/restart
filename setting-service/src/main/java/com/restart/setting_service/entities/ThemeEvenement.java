package com.restart.setting_service.entities;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * L'ACTIVATION d'un thème/événement saisonnier.
 *
 * <p>Le LOOK (couleur, décor, hero, emoji) vit dans le frontend ; ici on ne
 * garde que l'état : actif, sa fenêtre et un message optionnel.
 *
 * <p>{@link Persistable} parce que l'{@code id} (ex. « noel ») est assigné par
 * l'application : sans cela, Spring Data R2DBC émettrait un UPDATE pour une
 * ligne jamais insérée, et le {@code save()} serait silencieusement sans effet.
 */
@Table("theme_evenement")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ThemeEvenement implements Persistable<String> {

    @Id
    private String id;

    private Boolean actif;

    private LocalDateTime debut;

    private LocalDateTime fin;

    @Column("message_override")
    private String messageOverride;

    @Column("hero_document_id")
    private String heroDocumentId;

    @Column("updated_at")
    private LocalDateTime updatedAt;

    @Transient
    @Builder.Default
    private boolean newEntity = true;

    @Override
    public boolean isNew() {
        return newEntity;
    }

    public void markNotNew() {
        this.newEntity = false;
    }
}
