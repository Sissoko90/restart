package com.restart.delivery_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.util.UUID;

/**
 * La configuration de rappel (webhook) d'un partenaire : l'URL de SON endpoint,
 * et le secret dont delivery signe chaque appel sortant.
 *
 * <h2>Le secret de signature est récupérable (contrairement à la clé d'API)</h2>
 *
 * La clé d'API entrante n'est gardée qu'en SHA-256 : on ne fait que la vérifier.
 * Ici c'est l'inverse — delivery SIGNE chaque envoi en HMAC avec ce secret, donc
 * doit pouvoir le relire. C'est un secret partagé de signature (même nature que
 * {@code gateway.secret.key}), pas une empreinte de justificatif. Voir V10.
 */
@Getter
@Setter
@Table("partenaire_webhook")
public class PartenaireWebhook extends BaseEntity {

    @Column("partenaire_id")
    private UUID partenaireId;

    private String url;

    @Column("signing_secret")
    private String signingSecret;

    private Boolean actif = true;
}
