package com.restart.delivery_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Un véhicule : le moyen d'un livreur.
 *
 * <p>{@code type} est une chaîne libre contrôlée par l'applicatif
 * ({@code VELO}, {@code MOTO}, {@code VOITURE}, {@code CAMIONNETTE}) plutôt qu'un
 * enum figé : la flotte réelle varie par pays, et une liste fermée obligerait
 * une migration à chaque ajout. {@code capacitePoidsGrammes} sert la contrainte
 * dure de compatibilité colis/véhicule.
 */
@Getter
@Setter
@Table("vehicule")
public class Vehicule extends BaseEntity {

    @Column("livreur_id")
    private UUID livreurId;

    @Column("partenaire_id")
    private UUID partenaireId;

    private String type;

    private String immatriculation;

    @Column("capacite_poids_grammes")
    private Integer capacitePoidsGrammes;

    private Boolean actif = true;
}
