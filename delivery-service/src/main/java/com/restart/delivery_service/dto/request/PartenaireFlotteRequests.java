package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Les corps de requête de la flotte EN LIBRE-SERVICE PARTENAIRE (livreurs DÉJÀ
 * rattachés + véhicules). La CRÉATION d'un livreur ne passe pas par ici : elle
 * exige le consentement de l'intéressé et emprunte le flux d'invitation
 * ({@code InvitationRequests}).
 *
 * <h2>Pourquoi des records distincts de {@code FleetRequests} (admin)</h2>
 *
 * Un partenaire ne choisit NI son {@code partenaireId} (c'est le sien, résolu du
 * jeton), NI le {@code typePrestation} (forcé à {@code PARTNER_MANAGED}) : les
 * exposer dans le corps laisserait un partenaire rattacher un livreur à un AUTRE
 * partenaire, ou se faire passer pour la flotte interne. Ces champs sont donc
 * absents ici et imposés côté serveur. {@code vehiculeId} / {@code livreurId} de
 * rattachement sont, eux, revérifiés comme appartenant au partenaire.
 */
public final class PartenaireFlotteRequests {

    private PartenaireFlotteRequests() {
    }

    /** Modifier un livreur du partenaire. Son compte n'est jamais modifié. */
    public record MajLivreurDuPartenaire(
            @NotBlank @Size(max = 200) String nom,
            @Size(max = 40) String telephone,
            UUID zoneBaseId,
            @PositiveOrZero Integer capaciteMax,
            UUID vehiculeId) {
    }

    /** Enregistrer ou modifier un véhicule du partenaire (mêmes champs). */
    public record VehiculeDuPartenaire(
            @NotBlank @Size(max = 40) String type,
            @Size(max = 40) String immatriculation,
            @PositiveOrZero Integer capacitePoidsGrammes,
            UUID livreurId) {
    }
}
