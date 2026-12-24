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
 * Une bannière promotionnelle.
 *
 * <p>Plusieurs coexistent : le site fait tourner en tête celles qui sont
 * {@code actif} ET dans leur fenêtre ({@code debut}/{@code fin}), triées par
 * {@code ordre}. L'{@code id} est généré par la base : nul avant insertion,
 * Spring Data R2DBC émet alors un INSERT puis le renseigne.
 */
@Table("banniere")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Banniere {

    @Id
    private UUID id;

    private String message;

    private String lien;

    /** Teinte d'affichage : « promo », « info », « warning ». */
    private String ton;

    private Boolean actif;

    private Integer ordre;

    /** Début de la fenêtre d'affichage ; {@code null} = pas de borne de début. */
    private LocalDateTime debut;

    /** Fin de la fenêtre d'affichage ; {@code null} = sans fin. */
    private LocalDateTime fin;

    @Column("image_document_id")
    private String imageDocumentId;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;
}
