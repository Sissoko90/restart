package com.restart.market_service.entities;

import com.restart.market_service.enums.TypeMouvementStock;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Une ligne d'historique de stock : une variation, et sa cause.
 *
 * <p>{@code quantite} est SIGNEE — negative pour une sortie (reservation),
 * positive pour une entree (restitution, reappro). {@code stockAvant} et
 * {@code stockApres} sont des temoins facultatifs : sur le chemin interne de
 * reservation, on ne les lit pas s'il faut un aller-retour supplementaire, pour
 * ne pas alourdir une requete chaude.
 */
@Table("mouvement_stock")
public class MouvementStock extends BaseEntity {

    @Column("variante_id")
    private UUID varianteId;

    @Column("produit_id")
    private UUID produitId;

    @Column("boutique_id")
    private UUID boutiqueId;

    @Column("type")
    private TypeMouvementStock type;

    @Column("quantite")
    private Integer quantite;

    @Column("stock_avant")
    private Integer stockAvant;

    @Column("stock_apres")
    private Integer stockApres;

    @Column("motif")
    private String motif;

    @Column("auteur")
    private String auteur;

    public UUID getVarianteId() { return varianteId; }
    public void setVarianteId(UUID varianteId) { this.varianteId = varianteId; }

    public UUID getProduitId() { return produitId; }
    public void setProduitId(UUID produitId) { this.produitId = produitId; }

    public UUID getBoutiqueId() { return boutiqueId; }
    public void setBoutiqueId(UUID boutiqueId) { this.boutiqueId = boutiqueId; }

    public TypeMouvementStock getType() { return type; }
    public void setType(TypeMouvementStock type) { this.type = type; }

    public Integer getQuantite() { return quantite; }
    public void setQuantite(Integer quantite) { this.quantite = quantite; }

    public Integer getStockAvant() { return stockAvant; }
    public void setStockAvant(Integer stockAvant) { this.stockAvant = stockAvant; }

    public Integer getStockApres() { return stockApres; }
    public void setStockApres(Integer stockApres) { this.stockApres = stockApres; }

    public String getMotif() { return motif; }
    public void setMotif(String motif) { this.motif = motif; }

    public String getAuteur() { return auteur; }
    public void setAuteur(String auteur) { this.auteur = auteur; }
}
