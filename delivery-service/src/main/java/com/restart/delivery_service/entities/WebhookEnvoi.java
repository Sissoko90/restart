package com.restart.delivery_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Un envoi de webhook à faire (outbox HTTP) : un événement sérialisé, destiné à
 * l'URL d'un partenaire, publié de façon FIABLE.
 *
 * <h2>Même discipline qu'un outbox Kafka, mais en HTTP</h2>
 *
 * On écrit la ligne {@code A_ENVOYER} dans la même transaction que l'événement
 * métier ; un relais la POSTe signée puis la marque {@code ENVOYE}. Un échec
 * incrémente {@code tentatives} et repousse {@code prochaineTentativeLe}
 * (backoff) ; au-delà du plafond, {@code ECHEC}. L'{@code url} est figée à
 * l'enfilement, mais la signature utilise le secret COURANT de la config.
 */
@Getter
@Setter
@Table("partenaire_webhook_envoi")
public class WebhookEnvoi extends BaseEntity {

    @Column("partenaire_id")
    private UUID partenaireId;

    private String url;

    @Column("type_evenement")
    private String typeEvenement;

    private String payload;

    /** A_ENVOYER | ENVOYE | ECHEC. */
    private String statut = "A_ENVOYER";

    private Integer tentatives = 0;

    @Column("prochaine_tentative_le")
    private LocalDateTime prochaineTentativeLe;

    @Column("derniere_erreur")
    private String derniereErreur;
}
