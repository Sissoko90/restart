package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.TypePrestation;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * Un livreur : une personne qui exécute des missions.
 *
 * <p>Référence le compte auth ({@code authUserId}) sans dupliquer son identité :
 * delivery ne garde qu'un instantané de contact pour l'exploitation. Un livreur
 * de flotte interne a {@code typePrestation=INTERNAL_FLEET} et pas de
 * {@code partenaireId} ; un livreur d'un prestataire porte son {@code partenaireId}.
 * {@code chargeCourante}/{@code capaciteMax} servent la contrainte dure de
 * capacité du dispatch.
 */
@Getter
@Setter
@Table("livreur")
public class Livreur extends BaseEntity {

    @Column("auth_user_id")
    private String authUserId;

    private String nom;

    private String telephone;

    private Boolean actif = true;

    @Column("type_prestation")
    private TypePrestation typePrestation = TypePrestation.INTERNAL_FLEET;

    @Column("partenaire_id")
    private UUID partenaireId;

    /** Zone geo de rattachement (nullable). */
    @Column("zone_base_id")
    private UUID zoneBaseId;

    @Column("capacite_max")
    private Integer capaciteMax;

    @Column("charge_courante")
    private Integer chargeCourante = 0;

    @Column("vehicule_id")
    private UUID vehiculeId;

    /**
     * Horodatage d'effacement RGPD (nul tant que l'identité est intacte). Posé par
     * {@code anonymiserPour} ; une fois non nul, l'administration ne peut plus ni
     * réécrire ni réactiver ce livreur (les UPDATE sont gardés sur sa nullité).
     */
    @Column("anonymise_le")
    private java.time.LocalDateTime anonymiseLe;
}
