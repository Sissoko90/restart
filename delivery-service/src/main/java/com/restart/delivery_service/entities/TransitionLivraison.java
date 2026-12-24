package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Une ligne du registre d'historique des états ({@code delivery_statut_historique}).
 *
 * <p>Écrite dans la MÊME transaction que le changement d'état (jamais après) :
 * un état sans sa ligne d'historique, ou l'inverse, serait un audit faux. Elle
 * garde QUI a demandé la transition et à quel TITRE ({@link RoleDeTransition}).
 * Append-only : rien ne la modifie après création.
 */
@Getter
@Setter
@Table("delivery_statut_historique")
public class TransitionLivraison extends BaseEntity {

    @Column("delivery_id")
    private UUID deliveryId;

    /** État de départ. Nullable pour la toute première ligne (création). */
    @Column("de_statut")
    private StatutLivraison deStatut;

    @Column("vers_statut")
    private StatutLivraison versStatut;

    /** Sujet (id auth) ou {@code SYSTEME}. */
    @Column("par_qui")
    private String parQui;

    private RoleDeTransition role;

    private String motif;
}
