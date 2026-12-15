package com.restart.market_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Une image de la galerie d'affiches d'une marque, par reference.
 *
 * <p>{@code documentId} designe un document de media-service (type
 * {@code IMAGE_MARQUE}, signable sans proprietaire). Calque exact de
 * {@link BoutiqueImage} : market-service ne garde que la reference et l'ordre,
 * et signe l'URL a la lecture.
 */
@Table("marque_image")
public class MarqueImage extends BaseEntity {

    @Column("marque_id")
    private UUID marqueId;

    @Column("document_id")
    private String documentId;

    @Column("ordre")
    private Integer ordre;

    public UUID getMarqueId() { return marqueId; }
    public void setMarqueId(UUID marqueId) { this.marqueId = marqueId; }

    public String getDocumentId() { return documentId; }
    public void setDocumentId(String documentId) { this.documentId = documentId; }

    public Integer getOrdre() { return ordre; }
    public void setOrdre(Integer ordre) { this.ordre = ordre; }
}
