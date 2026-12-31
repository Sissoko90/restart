package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.MotifPenalite;
import com.restart.delivery_service.enums.StatutPenalite;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une pénalité infligée à un partenaire pour un manquement aux conditions de
 * service de SanKadi.
 *
 * <p>Émise par l'admin, vue en lecture par le partenaire. Tant qu'elle est
 * {@code EMISE}, elle s'impute sur le net à régler du partenaire — par déduction
 * agrégée (voir {@code PartenaireDashboardService}), SANS réécrire les lignes de
 * règlement immuables. {@code livraisonId} est optionnel (pénalité visant une
 * mission précise ou non). {@code emisePar} est l'admin décideur ; {@code createdAt}
 * tient lieu de date d'émission.
 */
@Getter
@Setter
@Table("penalite")
public class Penalite extends BaseEntity {

    @Column("partenaire_id")
    private UUID partenaireId;

    /** Mission visée, le cas échéant (nullable). */
    @Column("livraison_id")
    private UUID livraisonId;

    private MotifPenalite motif;

    /** Montant en unités entières (XOF), comme le grand-livre. */
    private Long montant;

    private String devise = "XOF";

    private StatutPenalite statut = StatutPenalite.EMISE;

    /** Précision libre (obligatoire de fait pour le motif AUTRE). */
    private String note;

    /** Identifiant de l'admin qui a émis la pénalité. */
    @Column("emise_par")
    private String emisePar;

    /**
     * Qui a annulé la pénalité, et quand. Posés par l'écriture d'annulation
     * (jamais à l'émission) : annuler une sanction financière est un acte qui
     * doit être traçable (non-répudiation), symétrique de {@link #emisePar}.
     */
    @Column("annulee_par")
    private String annuleePar;

    @Column("annulee_le")
    private LocalDateTime annuleeLe;
}
