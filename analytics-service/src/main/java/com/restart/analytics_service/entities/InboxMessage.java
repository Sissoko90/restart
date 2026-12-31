package com.restart.analytics_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * Une ligne d'inbox : la trace qu'un evenement a DEJA ete traite. Calque
 * delivery-service.
 *
 * <p>{@code cle} est une cle de deduplication UNIQUE (l'id de commande pour
 * {@code order.paid}). On insere via {@code INSERT ... ON CONFLICT DO NOTHING} :
 * 0 ligne touchee = deja traite, on absorbe l'evenement. Protege des
 * re-livraisons Kafka et des evenements en retard.
 */
@Getter
@Setter
@Table("inbox_message")
public class InboxMessage extends BaseEntity {

    /** Cle de deduplication unique. */
    private String cle;

    @Column("type_evenement")
    private String typeEvenement;

    @Column("traite_le")
    private LocalDateTime traiteLe;
}
