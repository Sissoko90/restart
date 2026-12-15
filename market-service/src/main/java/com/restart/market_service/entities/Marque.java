package com.restart.market_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Une marque : un referentiel TRANSVERSE aux boutiques, tenu par l'administration.
 *
 * <h2>Elle n'appartient a aucune boutique</h2>
 *
 * Deux vendeurs peuvent referencer la meme marque sur leurs articles. Elle est
 * donc posee par l'administration (comme une {@link Categorie}), et porte sa
 * propre identite de VITRINE — histoire, reseaux, video, galerie — a l'image de
 * la « signature » d'une boutique, mais sans dossier administratif.
 *
 * <h2>Le slug ne vient JAMAIS du formulaire</h2>
 *
 * Il est derive du nom a la creation, et ne change plus : une URL publiee et
 * indexee ne doit pas mourir sur une correction de libelle. Meme regle que le
 * slug d'une categorie.
 *
 * <p>Logo et banniere sont des REFERENCES a media-service (type IMAGE_MARQUE,
 * signable sans proprietaire), signees a la lecture — jamais le binaire.
 */
@Table("marque")
public class Marque extends BaseEntity {

    @Column("nom")
    private String nom;

    @Column("slug")
    private String slug;

    @Column("logo_document_id")
    private String logoDocumentId;

    @Column("banniere_document_id")
    private String banniereDocumentId;

    /* --- Identité de VITRINE (publique), comme la signature d'une boutique. --- */

    @Column("histoire")
    private String histoire;

    @Column("site_web")
    private String siteWeb;

    @Column("facebook")
    private String facebook;

    @Column("instagram")
    private String instagram;

    @Column("whatsapp")
    private String whatsapp;

    @Column("video_url")
    private String videoUrl;

    @Column("actif")
    private Boolean actif;

    @Column("position")
    private Integer position;

    public String getNom() { return nom; }
    public void setNom(String nom) { this.nom = nom; }

    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }

    public String getLogoDocumentId() { return logoDocumentId; }
    public void setLogoDocumentId(String logoDocumentId) { this.logoDocumentId = logoDocumentId; }

    public String getBanniereDocumentId() { return banniereDocumentId; }
    public void setBanniereDocumentId(String banniereDocumentId) { this.banniereDocumentId = banniereDocumentId; }

    public String getHistoire() { return histoire; }
    public void setHistoire(String histoire) { this.histoire = histoire; }

    public String getSiteWeb() { return siteWeb; }
    public void setSiteWeb(String siteWeb) { this.siteWeb = siteWeb; }

    public String getFacebook() { return facebook; }
    public void setFacebook(String facebook) { this.facebook = facebook; }

    public String getInstagram() { return instagram; }
    public void setInstagram(String instagram) { this.instagram = instagram; }

    public String getWhatsapp() { return whatsapp; }
    public void setWhatsapp(String whatsapp) { this.whatsapp = whatsapp; }

    public String getVideoUrl() { return videoUrl; }
    public void setVideoUrl(String videoUrl) { this.videoUrl = videoUrl; }

    public Boolean getActif() { return actif; }
    public void setActif(Boolean actif) { this.actif = actif; }

    public Integer getPosition() { return position; }
    public void setPosition(Integer position) { this.position = position; }
}
