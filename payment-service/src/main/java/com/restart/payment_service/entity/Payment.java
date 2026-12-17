package com.restart.payment_service.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Une transaction de paiement.
 *
 * <p>{@code commandeId} est une référence OPAQUE (payment-service ne connaît pas
 * le domaine d'un projet). {@code referenceUnique} est notre identifiant envoyé
 * au fournisseur (l'{@code order_id} d'Orange) : UNIQUE par tentative, car Orange
 * refuse un {@code order_id} déjà vu (erreur 1204).
 *
 * <p>{@code notifToken} est stocké à l'initiation pour vérifier l'authenticité
 * du webhook en V2. Clé assignée par l'application -> {@link Persistable}.
 */
@Table("payment")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Payment implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column("commande_id")
    private String commandeId;

    /**
     * Propriétaire du paiement, posé par l'appelant de confiance (order-service
     * via /internal). Opaque pour ce service ; sert à refuser GET /payments/{id}
     * à un autre que le propriétaire (IDOR). Peut être null (init par un service
     * sans utilisateur).
     */
    @Column("utilisateur_id")
    private String utilisateurId;

    /** Nom de {@link com.restart.payment_service.enums.CodeFournisseur}. */
    private String provider;

    @Column("reference_unique")
    private String referenceUnique;

    private BigDecimal montant;

    private String devise;

    /** Nom de {@link com.restart.payment_service.enums.StatutPaiement}. */
    private String statut;

    @Column("pay_token")
    private String payToken;

    @Column("notif_token")
    private String notifToken;

    private String txnid;

    @Column("payment_url")
    private String paymentUrl;

    @Column("created_at")
    private Instant createdAt;

    @Column("updated_at")
    private Instant updatedAt;

    /**
     * Langue souhaitée pour la page de paiement (paramètre d'initiation, NON
     * persisté). Le fournisseur la traduit vers ce qu'il accepte (Orange : fr/en,
     * l'arabe bascule en en).
     */
    @Transient
    private String lang;

    @Transient
    @Builder.Default
    private boolean newEntity = true;

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    public void markNotNew() {
        this.newEntity = false;
    }
}
