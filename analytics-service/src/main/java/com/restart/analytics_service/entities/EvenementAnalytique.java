package com.restart.analytics_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Un evenement comportemental, APPEND-ONLY.
 *
 * <h2>Pseudonymise, jamais nominatif</h2>
 *
 * {@code sujetPseudonyme} est le HMAC-SHA256 de l'authUserId (voir
 * {@code PseudonymisationService}), stable pour permettre erasure/export, mais
 * non reversible. Nul autorise (evenement anonyme differe, hors incrément 1).
 *
 * <h2>Le payload est du TEXTE JSON</h2>
 *
 * Stocke en colonne {@code jsonb}-compatible mais mappe en {@code String} :
 * r2dbc-postgresql est de portee {@code runtime}, son type natif {@code Json}
 * n'est pas disponible a la compilation, et l'incrément 1 n'interroge jamais
 * l'interieur du payload (l'agregation lit les colonnes indexees). On garde donc
 * le texte brut, ecrit et relu sans coupler l'entite au pilote.
 */
@Getter
@Setter
@Table("evenement_analytique")
public class EvenementAnalytique extends BaseEntity {

    /** Type du catalogue valide (ProductViewed, SearchPerformed, ...). */
    private String type;

    @Column("sujet_pseudonyme")
    private String sujetPseudonyme;

    @Column("produit_id")
    private UUID produitId;

    @Column("categorie_id")
    private UUID categorieId;

    @Column("boutique_id")
    private UUID boutiqueId;

    private String zone;

    @Column("session_id")
    private String sessionId;

    @Column("occurred_at")
    private LocalDateTime occurredAt;

    /** Attributs libres de l'evenement, serialises en JSON (texte). */
    private String payload;
}
