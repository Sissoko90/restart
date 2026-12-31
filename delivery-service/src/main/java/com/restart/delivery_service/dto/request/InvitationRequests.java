package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Les corps de requête du flux d'INVITATION de livreur.
 *
 * <h2>Le partenaire décrit un contact, jamais un compte</h2>
 *
 * {@link InviterLivreur} ne porte PAS d'{@code authUserId} : le partenaire ne
 * peut pas désigner le compte d'un tiers. Il décrit qui il veut (nom, et un
 * contact qu'il connaît) et prépare les paramètres d'exploitation. Le compte
 * rattaché est celui de l'invité qui accepte ({@link AccepterInvitation}),
 * authentifié — son {@code sub}, jamais une valeur du corps. L'aperçu
 * ({@link ApercuDemande}) prend aussi le jeton dans le CORPS, pour le garder hors
 * de l'URL (il ne fuite ni dans les journaux ni dans l'historique).
 */
public final class InvitationRequests {

    private InvitationRequests() {
    }

    /**
     * Inviter un livreur : un contact à convier, et les paramètres à pré-remplir.
     *
     * <p>Les {@code *Ref} sont des documentId (media-service) que le partenaire
     * TÉLÉVERSE — pièce d'identité, permis, photo — joints à l'enregistrement et
     * portés au livreur à l'acceptation, pour validation par l'admin. Le partenaire
     * ne saisit PAS les numéros de certification (établis par l'admin).
     */
    public record InviterLivreur(
            @NotBlank @Size(max = 200) String nom,
            @Size(max = 40) String telephone,
            @Email @Size(max = 200) String email,
            UUID zoneBaseId,
            @PositiveOrZero Integer capaciteMax,
            UUID vehiculeId,
            @Size(max = 80) String pieceIdentiteRef,
            @Size(max = 80) String permisRef,
            @Size(max = 300) String photoProfilRef) {
    }

    /** Accepter une invitation : le jeton reçu. Le compte lié sera celui de l'appelant. */
    public record AccepterInvitation(
            @NotBlank @Size(max = 200) String token) {
    }

    /** Aperçu d'une invitation avant de l'accepter (jeton hors de l'URL). */
    public record ApercuDemande(
            @NotBlank @Size(max = 200) String token) {
    }
}
