package com.restart.delivery_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Un colis d'une livraison. Une mission peut en porter plusieurs (vente
 * multi-lignes d'une même boutique regroupée).
 *
 * <p>Les dimensions et le poids servent les contraintes dures du dispatch
 * (compatibilité véhicule). Nullables : toutes les boutiques ne les saisissent
 * pas, et l'exiger ferait inventer un chiffre.
 */
@Getter
@Setter
@Table("colis")
public class Colis extends BaseEntity {

    @Column("delivery_id")
    private UUID deliveryId;

    private String description;

    @Column("poids_grammes")
    private Integer poidsGrammes;

    @Column("longueur_cm")
    private Integer longueurCm;

    @Column("largeur_cm")
    private Integer largeurCm;

    @Column("hauteur_cm")
    private Integer hauteurCm;

    /** Valeur déclarée (unités entières, pour l'assurance/litige). Nullable. */
    @Column("valeur_declaree")
    private Long valeurDeclaree;

    private Boolean fragile = false;
}
