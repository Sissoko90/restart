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
 * Un evenement commercial (type « calendrier de l'avent »).
 *
 * <p>Une periode porteuse d'une image, d'une fenetre {@code debut}/{@code fin} et
 * d'un statut DERIVE a la lecture (BROUILLON / PROGRAMME / ACTIF / TERMINE). Il
 * est joignable publiquement par son {@code slug} (derive du nom, unique). Les
 * « cases » du calendrier sont des {@link JourneeEvenement}, rattachees par
 * {@code evenement_id}. L'{@code id} est genere par la base.
 */
@Table("evenement")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Evenement {

    @Id
    private UUID id;

    private String nom;

    /** Adresse publique de l'evenement, derivee du nom, unique. */
    private String slug;

    private String description;

    /** Debut de la fenetre ; {@code null} = pas de borne de debut. */
    private LocalDateTime debut;

    /** Fin de la fenetre ; {@code null} = sans fin. */
    private LocalDateTime fin;

    @Column("image_document_id")
    private String imageDocumentId;

    private Boolean actif;

    private Integer position;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;
}
