package com.restart.delivery_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une ligne d'outbox : un événement à publier de façon FIABLE.
 *
 * <h2>Pourquoi un outbox</h2>
 *
 * Publier sur Kafka depuis une transaction métier expose au défaut classique :
 * la transaction s'engage mais la publication échoue (ou l'inverse). On écrit
 * donc l'événement dans CETTE table, dans la même transaction que le changement
 * d'état ; un relais ({@code OutboxRelay}) le publie ensuite puis marque
 * {@code envoye=true}. Au pire l'événement part deux fois — les consommateurs
 * sont idempotents (inbox).
 */
@Getter
@Setter
@Table("outbox")
public class OutboxMessage extends BaseEntity {

    @Column("aggregate_type")
    private String aggregateType;

    @Column("aggregate_id")
    private UUID aggregateId;

    @Column("type_evenement")
    private String typeEvenement;

    private String topic;

    /** Clé de partition Kafka (nullable). */
    private String cle;

    /** Charge utile JSON (Jackson 2). */
    private String payload;

    private Boolean envoye = false;

    @Column("envoye_le")
    private LocalDateTime envoyeLe;

    private Integer tentatives = 0;
}
