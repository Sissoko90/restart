package com.restart.setting_service.entities;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une image du HERO par défaut (hors événement).
 *
 * <p>Plusieurs coexistent : le site fait tourner celles qui sont {@code actif},
 * triées par {@code ordre}. L'{@code id} est généré par la base : nul avant
 * insertion, Spring Data R2DBC émet alors un INSERT puis le renseigne. Le
 * binaire n'est jamais ici : seulement la {@code imageDocumentId}, signée à la
 * lecture.
 */
@Table("hero_image")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HeroImage {

    @Id
    private UUID id;

    @Column("image_document_id")
    private String imageDocumentId;

    private String titre;

    private String lien;

    private Boolean actif;

    private Integer ordre;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;
}
