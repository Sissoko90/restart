package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Les corps de requête de l'adhésion partenaire. Regroupés : ils ne servent que
 * ce chantier et se lisent mieux côte à côte.
 *
 * <h2>Deux acteurs, deux moments</h2>
 *
 * Le <b>demandeur</b> dépose une {@link DemandeAdhesion} (ce qu'il déclare de sa
 * société). L'<b>administrateur</b> tranche ensuite : {@link DecisionApprobation}
 * (statut APPROUVÉ + conditions commerciales) ou {@link DecisionRefus} (motif).
 * {@link ConditionsPartenaire} sert l'édition ultérieure des conditions. Le
 * demandeur ne fixe JAMAIS sa rémunération : elle est posée par l'admin à
 * l'approbation.
 */
public final class AdhesionRequests {

    private AdhesionRequests() {
    }

    /** Dépôt d'une demande d'adhésion par un compte connecté. */
    public record DemandeAdhesion(
            @NotBlank @Size(max = 200) String nom,
            @Email @Size(max = 320) String contactEmail,
            @Size(max = 40) String contactTelephone,
            /** JSON des zones geo couvertes (null = partout). Finalisé par l'admin. */
            @Size(max = 4000) String zonesCouvertes,
            /**
             * Version des conditions du partenariat que le demandeur déclare avoir
             * lue et acceptée. Le service refuse le dépôt si elle ne correspond pas
             * à la version courante (on ne peut pas accepter un texte périmé).
             */
            @Size(max = 32) String conditionsVersion) {
    }

    /**
     * Décision d'approbation : l'admin pose les conditions. Rémunération par PART
     * (pourcentage) OU FORFAIT (montant entier), jamais contrôlée ici qu'au plan
     * du format — la cohérence « l'un ou l'autre » est tranchée par le service.
     */
    public record DecisionApprobation(
            @PositiveOrZero BigDecimal partRemunerationPourcent,
            @PositiveOrZero Long forfait,
            @Size(max = 4000) String zonesCouvertes) {
    }

    /** Décision de refus : le motif est rendu au demandeur. */
    public record DecisionRefus(
            @NotBlank @Size(max = 2000) String motif) {
    }

    /**
     * Émission d'une clé d'API pour le système d'un partenaire (admin). Le
     * {@code libelle} est un repère libre (« flotte Bamako », « bac à sable »)
     * pour s'y retrouver quand plusieurs clés coexistent (rotation).
     */
    public record EmissionCleApi(
            @Size(max = 120) String libelle) {
    }

    /**
     * Définition de l'URL de rappel (webhook) d'un partenaire (admin). L'URL est
     * validée anti-SSRF (https + cible publique) par le service ; ici seul le
     * format/longueur est contrôlé.
     */
    public record ConfigWebhook(
            @NotBlank @Size(max = 2048) String url) {
    }

    /** Édition des conditions d'un partenaire (admin). */
    public record ConditionsPartenaire(
            @NotBlank @Size(max = 200) String nom,
            @Email @Size(max = 320) String contactEmail,
            @Size(max = 40) String contactTelephone,
            @Size(max = 4000) String zonesCouvertes,
            @PositiveOrZero BigDecimal partRemunerationPourcent,
            @PositiveOrZero Long forfait) {
    }
}
