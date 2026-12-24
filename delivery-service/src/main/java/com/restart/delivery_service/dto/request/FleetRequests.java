package com.restart.delivery_service.dto.request;

import com.restart.delivery_service.enums.TypePrestation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Les corps de requête de la gestion de flotte (admin). Regroupés : ils ne vivent
 * que par ce chantier et se lisent mieux côte à côte que dispersés en six
 * fichiers d'une ligne.
 *
 * <h2>Pourquoi l'admin fournit un {@code authUserId}</h2>
 *
 * Un livreur de flotte EST un compte auth (c'est son {@code sub} de jeton qui
 * ouvre le portail {@code /livreur}). delivery n'est pas l'autorité d'identité :
 * il ne crée pas de compte, il RATTACHE un compte existant au rôle de livreur.
 * L'admin saisit donc l'identifiant du compte (même esprit que le dispatch manuel
 * par identifiant) ; un sélecteur par recherche de compte viendra plus tard. Le
 * lien est posé à la création et n'est plus modifiable ensuite (changer de compte
 * = un autre livreur).
 */
public final class FleetRequests {

    private FleetRequests() {
    }

    /** Enregistrer un livreur : rattacher un compte auth au rôle de livreur. */
    public record LivreurCreate(
            @NotBlank @Size(max = 100) String authUserId,
            @NotBlank @Size(max = 200) String nom,
            @Size(max = 40) String telephone,
            @NotNull TypePrestation typePrestation,
            UUID partenaireId,
            UUID zoneBaseId,
            @PositiveOrZero Integer capaciteMax,
            UUID vehiculeId) {
    }

    /** Modifier un livreur. Son compte ({@code authUserId}) n'est jamais modifié. */
    public record LivreurUpdate(
            @NotBlank @Size(max = 200) String nom,
            @Size(max = 40) String telephone,
            @NotNull TypePrestation typePrestation,
            UUID partenaireId,
            UUID zoneBaseId,
            @PositiveOrZero Integer capaciteMax,
            UUID vehiculeId) {
    }

    /** Enregistrer un véhicule. {@code type} libre et contrôlé par l'applicatif. */
    public record VehiculeCreate(
            @NotBlank @Size(max = 40) String type,
            @Size(max = 40) String immatriculation,
            @PositiveOrZero Integer capacitePoidsGrammes,
            UUID livreurId,
            UUID partenaireId) {
    }

    /** Modifier un véhicule. */
    public record VehiculeUpdate(
            @NotBlank @Size(max = 40) String type,
            @Size(max = 40) String immatriculation,
            @PositiveOrZero Integer capacitePoidsGrammes,
            UUID livreurId) {
    }
}
