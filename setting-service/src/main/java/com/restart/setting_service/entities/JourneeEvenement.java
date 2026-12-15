package com.restart.setting_service.entities;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une « case » du calendrier d'un evenement.
 *
 * <p>Une date simple ({@code jour}) ou une plage ({@code jour}..{@code jourFin},
 * type « 10-11 ») porteuse d'un titre, d'une description, d'un lien, d'une image
 * et d'un ciblage TRANSVERSE (categorie/marque du catalogue, SANS cle etrangere :
 * elles vivent dans market-service). Rattachee a un {@link Evenement} par
 * {@code evenementId} ; effacee avec lui (ON DELETE CASCADE).
 */
@Table("journee_evenement")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JourneeEvenement {

    @Id
    private UUID id;

    @Column("evenement_id")
    private UUID evenementId;

    private LocalDate jour;

    /** {@code null} = journee simple ; sinon fin de plage. */
    @Column("jour_fin")
    private LocalDate jourFin;

    private String titre;

    private String description;

    private String lien;

    /** Ciblage TRANSVERSE : categorie du catalogue ({@code null} = aucune). */
    @Column("cible_categorie_id")
    private UUID cibleCategorieId;

    /** Ciblage TRANSVERSE : marque du catalogue ({@code null} = aucune). */
    @Column("cible_marque_id")
    private UUID cibleMarqueId;

    @Column("image_document_id")
    private String imageDocumentId;

    private Boolean actif;

    private Integer ordre;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;
}
