package com.restart.delivery_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * Une ligne d'inbox : la trace qu'un événement a DÉJÀ été traité.
 *
 * <h2>Idempotence de consommation</h2>
 *
 * {@code cle} est une clé de déduplication UNIQUE (p. ex. l'id de commande pour
 * {@code order.paid}). Avant de traiter, on insère la ligne via un
 * {@code INSERT ... ON CONFLICT DO NOTHING} : 0 ligne touchée = déjà traité, on
 * absorbe l'événement. Cela protège des re-livraisons Kafka et des événements en
 * retard.
 */
@Getter
@Setter
@Table("inbox")
public class InboxMessage extends BaseEntity {

    /** Clé de déduplication unique. */
    private String cle;

    @Column("type_evenement")
    private String typeEvenement;

    @Column("traite_le")
    private LocalDateTime traiteLe;
}
