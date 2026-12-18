package com.restart.market_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Une declinaison : couleur, taille, prix et stock propres.
 *
 * <p>Un prix complet et non un supplement : une taille XXL a souvent son
 * propre prix, et un supplement negatif se lit mal.
 */
@Table("produit_variante")
public class ProduitVariante extends BaseEntity {

    @Column("produit_id")
    private UUID produitId;

    @Column("sku")
    private String sku;

    @Column("couleur")
    private String couleur;

    @Column("taille")
    private String taille;

    @Column("prix")
    private Long prix;

    /** Prix barre (promo). {@code null} = pas de promo. Une promo est une BAISSE : {@code ancienPrix > prix}, verifie au service. */
    @Column("ancien_prix")
    private Long ancienPrix;

    @Column("stock")
    private Integer stock;

    /** Seuil « stock faible » de l'onglet Stocks. {@code null} = repli applicatif (5). */
    @Column("seuil_alerte_stock")
    private Integer seuilAlerteStock;

    /** Prix de GROS, en plus petite unité monétaire. {@code null} = pas d'offre de gros sur cette variante. */
    @Column("prix_gros")
    private Long prixGros;

    /** Quantité minimale pour bénéficier du prix de gros (≥ 1). */
    @Column("quantite_mini_gros")
    private Integer quantiteMiniGros;

    @Column("actif")
    private Boolean actif;

    public UUID getProduitId() { return produitId; }
    public void setProduitId(UUID produitId) { this.produitId = produitId; }

    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }

    public String getCouleur() { return couleur; }
    public void setCouleur(String couleur) { this.couleur = couleur; }

    public String getTaille() { return taille; }
    public void setTaille(String taille) { this.taille = taille; }

    public Long getPrix() { return prix; }
    public void setPrix(Long prix) { this.prix = prix; }

    public Long getAncienPrix() { return ancienPrix; }
    public void setAncienPrix(Long ancienPrix) { this.ancienPrix = ancienPrix; }

    public Integer getStock() { return stock; }
    public void setStock(Integer stock) { this.stock = stock; }

    public Integer getSeuilAlerteStock() { return seuilAlerteStock; }
    public void setSeuilAlerteStock(Integer seuilAlerteStock) { this.seuilAlerteStock = seuilAlerteStock; }

    public Long getPrixGros() { return prixGros; }
    public void setPrixGros(Long prixGros) { this.prixGros = prixGros; }

    public Integer getQuantiteMiniGros() { return quantiteMiniGros; }
    public void setQuantiteMiniGros(Integer quantiteMiniGros) { this.quantiteMiniGros = quantiteMiniGros; }

    public Boolean getActif() { return actif; }
    public void setActif(Boolean actif) { this.actif = actif; }
}
