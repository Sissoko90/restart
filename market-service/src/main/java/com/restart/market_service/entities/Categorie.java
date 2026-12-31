package com.restart.market_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Un noeud de l'arbre du catalogue.
 *
 * <p>{@code parentId} nul designe une racine. Le {@code slug} est unique sur
 * tout l'arbre et non par niveau : une URL publique ne porte pas le chemin de
 * ses parents.
 */
@Table("categorie")
public class Categorie extends BaseEntity {

    @Column("parent_id")
    private UUID parentId;

    @Column("nom")
    private String nom;

    @Column("slug")
    private String slug;

    @Column("position")
    private Integer position;

    @Column("actif")
    private Boolean actif;

    /** Nom d'une icône lucide-react (ex. « Smartphone »). {@code null} = générique. */
    @Column("icone")
    private String icone;

    /** Jeton de teinte de la charte (ex. « ocean »). {@code null} = générique. */
    @Column("couleur")
    private String couleur;

    /**
     * Référence media-service d'une image d'illustration (type IMAGE_CATEGORIE).
     * {@code null} = la vitrine retombe sur l'icône + la teinte. Ce n'est PAS le
     * binaire : market-service signe cet identifiant à la lecture.
     */
    @Column("image_document_id")
    private String imageDocumentId;

    public UUID getParentId() { return parentId; }
    public void setParentId(UUID parentId) { this.parentId = parentId; }

    public String getNom() { return nom; }
    public void setNom(String nom) { this.nom = nom; }

    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }

    public Integer getPosition() { return position; }
    public void setPosition(Integer position) { this.position = position; }

    public Boolean getActif() { return actif; }
    public void setActif(Boolean actif) { this.actif = actif; }

    public String getIcone() { return icone; }
    public void setIcone(String icone) { this.icone = icone; }

    public String getCouleur() { return couleur; }
    public void setCouleur(String couleur) { this.couleur = couleur; }

    public String getImageDocumentId() { return imageDocumentId; }
    public void setImageDocumentId(String imageDocumentId) { this.imageDocumentId = imageDocumentId; }
}
