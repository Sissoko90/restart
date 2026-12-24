package com.restart.delivery_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Un point de la piste DURABLE d'une mission : là où le livreur est passé,
 * conservé en base après la fin de la course (le suivi Redis, lui, expire).
 *
 * <h2>Pourquoi cette table alors que le suivi est en Redis</h2>
 *
 * Le direct (position courante, piste affichée) reste en Redis, éphémère. Cette
 * entité est son JUMEAU durable : écrite à la cadence déjà sous-échantillonnée de
 * la piste (un point toutes les ~30 s, pas chaque relevé GPS), elle survit au TTL
 * pour le rejeu, le litige et la preuve de passage. Voir {@code V7__delivery_trace.sql}.
 *
 * <h2>L'horodatage du relevé est distinct des horodatages d'audit</h2>
 *
 * {@code releveLe} est l'instant où le livreur ÉTAIT à ce point (posé par le
 * serveur au relevé, repris de la piste). Les {@code createdAt}/{@code updatedAt}
 * de {@link BaseEntity} datent l'écriture en base — presque le même instant, mais
 * ce sont deux faits différents, et seul {@code releveLe} a un sens pour rejouer
 * un trajet dans l'ordre.
 */
@Table("delivery_trace")
public class TraceLivraison extends BaseEntity {

    @Column("delivery_id")
    private UUID deliveryId;

    private Double latitude;

    private Double longitude;

    @Column("releve_le")
    private LocalDateTime releveLe;

    public UUID getDeliveryId() {
        return deliveryId;
    }

    public void setDeliveryId(UUID deliveryId) {
        this.deliveryId = deliveryId;
    }

    public Double getLatitude() {
        return latitude;
    }

    public void setLatitude(Double latitude) {
        this.latitude = latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public void setLongitude(Double longitude) {
        this.longitude = longitude;
    }

    public LocalDateTime getReleveLe() {
        return releveLe;
    }

    public void setReleveLe(LocalDateTime releveLe) {
        this.releveLe = releveLe;
    }
}
