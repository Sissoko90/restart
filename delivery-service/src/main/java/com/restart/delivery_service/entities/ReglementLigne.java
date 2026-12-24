package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.StatutReglement;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Une ligne du grand-livre de règlement : ce que SanKadi doit à un livreur /
 * partenaire pour une mission.
 *
 * <h2>Immuable</h2>
 *
 * {@code net = brut + bonus − pénalités}, arrêté à la livraison. Une ligne posée
 * ne se réécrit pas : une correction se fait par une ligne de compensation, ce
 * qui empêche un même montant d'être réglé deux fois. Les montants sont en
 * unités entières (XOF sans centimes), comme order. Le versement réel est
 * DIFFÉRÉ (pas de rail de décaissement) : la ligne reste {@code A_REGLER}.
 */
@Getter
@Setter
@Table("reglement_ligne")
public class ReglementLigne extends BaseEntity {

    @Column("delivery_id")
    private UUID deliveryId;

    /** Qui est payé : {@code LIVREUR} ou {@code PARTENAIRE}. */
    @Column("beneficiaire_type")
    private String beneficiaireType;

    @Column("livreur_id")
    private UUID livreurId;

    @Column("partenaire_id")
    private UUID partenaireId;

    @Column("montant_brut")
    private Long montantBrut;

    @Column("montant_bonus")
    private Long montantBonus = 0L;

    @Column("montant_penalites")
    private Long montantPenalites = 0L;

    @Column("montant_net")
    private Long montantNet;

    private String devise;

    private StatutReglement statut = StatutReglement.A_REGLER;

    /** Référence lisible et unique de la ligne. */
    private String reference;

    private String note;
}
