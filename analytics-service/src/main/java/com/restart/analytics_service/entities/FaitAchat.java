package com.restart.analytics_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Un fait d'achat, derive de {@code order.paid}.
 *
 * <h2>Fait metier, pas evenement front</h2>
 *
 * Un evenement frontend n'est JAMAIS source d'un fait d'achat : celui-ci vient
 * exclusivement de la consommation de {@code order.paid} (voir
 * {@code OrderPaidAnalyticsListener}). Non soumis au gate consentement (stat
 * legitime), mais pseudonymise et soumis au RGPD.
 *
 * <p>{@code commandeId} est UNIQUE : c'est le pivot d'idempotence, double de
 * l'inbox, qui absorbe un rejeu Kafka.
 */
@Getter
@Setter
@Table("fait_achat")
public class FaitAchat extends BaseEntity {

    @Column("commande_id")
    private UUID commandeId;

    @Column("sujet_pseudonyme")
    private String sujetPseudonyme;

    @Column("boutique_id")
    private UUID boutiqueId;

    private String pays;

    private String ville;

    @Column("frais_livraison")
    private Long fraisLivraison;

    private String devise;

    @Column("occurred_at")
    private LocalDateTime occurredAt;
}
