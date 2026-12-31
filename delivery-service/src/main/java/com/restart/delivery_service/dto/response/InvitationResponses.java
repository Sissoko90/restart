package com.restart.delivery_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Les projections du flux d'invitation.
 *
 * <h2>Le jeton ne sort qu'une fois, l'empreinte jamais</h2>
 *
 * {@link InvitationCreee} porte le jeton EN CLAIR, et c'est la seule fois : il
 * n'est pas re-dérivable de l'empreinte stockée, et aucune relecture ne le rend.
 * {@link InvitationDetail} (listes) ne porte jamais le jeton ni son empreinte.
 */
public final class InvitationResponses {

    private InvitationResponses() {
    }

    /** Une invitation, vue du partenaire émetteur. Jamais le jeton ni son empreinte. */
    public record InvitationDetail(
            UUID id,
            String nom,
            String telephone,
            String email,
            String statut,
            LocalDateTime expireLe,
            LocalDateTime accepteLe,
            LocalDateTime createdAt) {
    }

    /** Le résultat d'une invitation créée : le détail + le jeton en clair (une seule fois). */
    public record InvitationCreee(
            InvitationDetail invitation,
            String token) {
    }

    /**
     * L'aperçu rendu à l'invité avant acceptation : juste de quoi décider. Pas
     * d'identifiant interne, pas de PII tierce au-delà de ce que l'invité a reçu.
     */
    public record InvitationApercu(
            String partenaireNom,
            String nom,
            String statut,
            LocalDateTime expireLe) {
    }
}
