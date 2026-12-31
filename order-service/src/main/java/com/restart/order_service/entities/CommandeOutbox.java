package com.restart.order_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une ligne d'outbox : un evenement a publier de facon FIABLE.
 *
 * <h2>Pourquoi un outbox, et non une publication directe</h2>
 *
 * Publier sur Kafka depuis la transaction du passage {@code PAYEE} exposerait au
 * defaut classique : la transaction s'engage mais la publication echoue, ou
 * l'inverse — et delivery ne cree alors jamais la livraison d'une commande
 * pourtant payee. On ecrit donc l'evenement ICI, dans la MEME transaction que le
 * changement de statut ({@code EmetteurCommandePayee}). {@code RelaisOutboxCommande}
 * le publie ensuite puis marque {@code envoye=true}. Au pire l'evenement part
 * deux fois : delivery est idempotent (inbox + {@code commande_id} UNIQUE).
 *
 * <p>Pas de {@code Persistable} : l'identifiant est produit par la base, comme
 * pour {@link Commande} (voir {@link BaseEntity}).
 */
@Table("commande_outbox")
public class CommandeOutbox extends BaseEntity {

    @Column("commande_id")
    private UUID commandeId;

    @Column("type_evenement")
    private String typeEvenement;

    private String topic;

    /** Cle de partition Kafka (l'identifiant de commande). */
    private String cle;

    /** Charge utile JSON (Jackson 2), serialisee a l'ecriture. */
    private String payload;

    private Boolean envoye = false;

    @Column("envoye_le")
    private LocalDateTime envoyeLe;

    private Integer tentatives = 0;

    public UUID getCommandeId() {
        return commandeId;
    }

    public void setCommandeId(UUID commandeId) {
        this.commandeId = commandeId;
    }

    public String getTypeEvenement() {
        return typeEvenement;
    }

    public void setTypeEvenement(String typeEvenement) {
        this.typeEvenement = typeEvenement;
    }

    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public String getCle() {
        return cle;
    }

    public void setCle(String cle) {
        this.cle = cle;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public Boolean getEnvoye() {
        return envoye;
    }

    public void setEnvoye(Boolean envoye) {
        this.envoye = envoye;
    }

    public LocalDateTime getEnvoyeLe() {
        return envoyeLe;
    }

    public void setEnvoyeLe(LocalDateTime envoyeLe) {
        this.envoyeLe = envoyeLe;
    }

    public Integer getTentatives() {
        return tentatives;
    }

    public void setTentatives(Integer tentatives) {
        this.tentatives = tentatives;
    }
}
