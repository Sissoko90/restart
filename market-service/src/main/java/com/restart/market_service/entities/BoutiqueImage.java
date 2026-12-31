package com.restart.market_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Une image de la galerie « affiches » d'une boutique, par reference.
 *
 * <p>{@code documentId} designe un document de media-service (type
 * {@code IMAGE_BOUTIQUE}, signable sans proprietaire). Meme principe que
 * {@link ProduitPhoto} : market-service ne garde que la reference et l'ordre,
 * et signe l'URL a la lecture.
 */
@Table("boutique_image")
public class BoutiqueImage extends BaseEntity {

    @Column("boutique_id")
    private UUID boutiqueId;

    @Column("document_id")
    private String documentId;

    @Column("ordre")
    private Integer ordre;

    public UUID getBoutiqueId() { return boutiqueId; }
    public void setBoutiqueId(UUID boutiqueId) { this.boutiqueId = boutiqueId; }

    public String getDocumentId() { return documentId; }
    public void setDocumentId(String documentId) { this.documentId = documentId; }

    public Integer getOrdre() { return ordre; }
    public void setOrdre(Integer ordre) { this.ordre = ordre; }
}
