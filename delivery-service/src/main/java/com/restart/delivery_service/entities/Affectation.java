package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.StatutAffectation;
import com.restart.delivery_service.enums.TypePrestation;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une offre d'affectation d'une mission à un livreur / partenaire.
 *
 * <h2>Une offre est TEMPORAIRE et anti-double-affectation</h2>
 *
 * Elle porte une échéance {@code expireLe} : passée sans réponse, un balayeur la
 * marque {@code EXPIREE}. L'acceptation est protégée par un {@code UPDATE ...
 * WHERE statut='OFFERTE'} (verrou optimiste) : deux livreurs ne peuvent pas
 * accepter la même mission — la seconde acceptation touche 0 ligne.
 */
@Getter
@Setter
@Table("affectation")
public class Affectation extends BaseEntity {

    @Column("delivery_id")
    private UUID deliveryId;

    @Column("type_prestation")
    private TypePrestation typePrestation;

    @Column("livreur_id")
    private UUID livreurId;

    @Column("partenaire_id")
    private UUID partenaireId;

    private StatutAffectation statut = StatutAffectation.OFFERTE;

    @Column("offert_le")
    private LocalDateTime offertLe;

    @Column("expire_le")
    private LocalDateTime expireLe;

    @Column("repondu_le")
    private LocalDateTime reponduLe;

    /** Score du moteur auto (nullable pour une affectation manuelle). */
    private java.math.BigDecimal score;

    /** Rang dans la proposition auto (1 = meilleur). Nullable si manuel. */
    private Integer rang;

    private String motif;
}
