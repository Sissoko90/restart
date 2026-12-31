package com.restart.delivery_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Les projections d'un partenaire. Regroupées : deux vues du même enregistrement,
 * selon qui regarde.
 *
 * <h2>Deux vues, pas une</h2>
 *
 * {@link PartenaireDetail} est la vue de l'<b>administrateur</b> : tout, y compris
 * le compte rattaché et l'auteur de la décision. {@link MonAdhesion} est la vue du
 * <b>demandeur</b> sur SA propre adhésion : son statut, ses conditions, le motif
 * d'un refus — mais pas l'identifiant de l'admin qui a tranché, qui n'a pas à
 * fuiter vers le demandeur.
 */
public final class PartenaireResponses {

    private PartenaireResponses() {
    }

    /** Vue administrateur d'une adhésion / d'un partenaire. */
    public record PartenaireDetail(
            UUID id,
            String authUserId,
            String nom,
            String statut,
            boolean actif,
            String contactEmail,
            String contactTelephone,
            String zonesCouvertes,
            BigDecimal partRemunerationPourcent,
            Long forfait,
            String motifRefus,
            LocalDateTime decideLe,
            String decidePar,
            String conditionsVersion,
            LocalDateTime conditionsAccepteesLe,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    /**
     * Indicateurs agrégés du tableau de bord partenaire. Montant en unités
     * mineures (centimes), comme partout dans delivery.
     */
    public record StatsPartenaire(
            long missionsTotal,
            long missionsLivrees,
            long missionsEnCours,
            long livreurs,
            long reglementsARegler,
            long montantNetAReglerMineur) {
    }

    /**
     * Une clé d'API fraîchement émise. Le {@code secret} n'apparaît QU'ICI, une
     * seule fois : delivery n'en garde que le hash et ne peut pas le relire. Il
     * est à transmettre au partenaire par un canal sûr, puis à oublier.
     */
    public record CleApiEmise(
            UUID id,
            String libelle,
            String clePublique,
            String secret) {
    }

    /**
     * Une clé d'API dans la liste admin : son identité et son état, JAMAIS le
     * secret (ni même son hash) — il n'est pas récupérable, seulement révocable.
     */
    public record CleApiResume(
            UUID id,
            String libelle,
            String clePublique,
            boolean actif,
            LocalDateTime revoqueLe,
            LocalDateTime createdAt) {
    }

    /**
     * La config de rappel après écriture, AVEC le secret de signature : l'admin
     * le transmet au partenaire pour qu'il vérifie les webhooks reçus. Secret
     * récupérable par nature (il sert à SIGNER), voir {@code PartenaireWebhook}.
     */
    public record WebhookConfigEmis(
            String url,
            boolean actif,
            String signingSecret) {
    }

    /** La config de rappel en lecture (admin) : l'URL et l'état, SANS le secret. */
    public record WebhookConfigResume(
            String url,
            boolean actif,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    /** Vue du demandeur sur SA propre adhésion. */
    public record MonAdhesion(
            UUID id,
            String nom,
            String statut,
            boolean actif,
            String contactEmail,
            String contactTelephone,
            String zonesCouvertes,
            BigDecimal partRemunerationPourcent,
            Long forfait,
            String motifRefus,
            LocalDateTime decideLe,
            String conditionsVersion,
            LocalDateTime conditionsAccepteesLe,
            LocalDateTime createdAt) {
    }
}
