package com.restart.market_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Un point-cle : une puce courte mise en avant pres du titre.
 *
 * <p>A distinguer de la {@link ProduitCaracteristique} (cle/valeur, destinee au
 * tableau de specifications) et de la description longue. Un point-cle est une
 * promesse de vente ramassee — « Livraison en 48 h », « Garantie 2 ans » — et
 * son {@code position} fixe l'ordre d'affichage.
 */
@Table("produit_point_cle")
public class ProduitPointCle extends BaseEntity {

    @Column("produit_id")
    private UUID produitId;

    @Column("texte")
    private String texte;

    @Column("position")
    private Integer position;

    public UUID getProduitId() { return produitId; }
    public void setProduitId(UUID produitId) { this.produitId = produitId; }

    public String getTexte() { return texte; }
    public void setTexte(String texte) { this.texte = texte; }

    public Integer getPosition() { return position; }
    public void setPosition(Integer position) { this.position = position; }
}
