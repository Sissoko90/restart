package com.restart.delivery_service.dto.request;

import com.restart.delivery_service.enums.TypePrestation;
import jakarta.validation.constraints.Email;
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

    /**
     * Enregistrer un livreur. {@code authUserId} est FACULTATIF : un livreur de
     * flotte interne peut exister sans compte application (le dispatcheur l'affecte
     * à la main) et être relié plus tard. Les champs d'identité (prénom, e-mail,
     * pièce, photo, permis) sont saisis ici ; le permis est exigé à la création
     * seulement si le véhicule affecté est une voiture (contrôle service).
     */
    public record LivreurCreate(
            @Size(max = 100) String authUserId,
            @NotBlank @Size(max = 200) String nom,
            @Size(max = 200) String prenom,
            @Size(max = 40) String telephone,
            @Email @Size(max = 100) String email,
            @Size(max = 120) String pieceIdentite,
            @Size(max = 300) String photoProfil,
            @Size(max = 120) String permis,
            @NotNull TypePrestation typePrestation,
            UUID partenaireId,
            UUID zoneBaseId,
            UUID boutiqueId,
            @PositiveOrZero Integer capaciteMax,
            UUID vehiculeId,
            // Documents téléversés (documentId media-service), facultatifs.
            @Size(max = 80) String pieceIdentiteRef,
            @Size(max = 80) String permisRef) {
    }

    /** Modifier un livreur. Son compte ({@code authUserId}) n'est jamais modifié. */
    public record LivreurUpdate(
            @NotBlank @Size(max = 200) String nom,
            @Size(max = 200) String prenom,
            @Size(max = 40) String telephone,
            @Email @Size(max = 100) String email,
            @Size(max = 120) String pieceIdentite,
            @Size(max = 300) String photoProfil,
            @Size(max = 120) String permis,
            @NotNull TypePrestation typePrestation,
            UUID partenaireId,
            UUID zoneBaseId,
            UUID boutiqueId,
            @PositiveOrZero Integer capaciteMax,
            UUID vehiculeId,
            @Size(max = 80) String pieceIdentiteRef,
            @Size(max = 80) String permisRef) {
    }

    /**
     * Enregistrer un véhicule. {@code type} libre et contrôlé par l'applicatif.
     * Les champs de la FICHE (couleur, photo, carte grise, vignette,
     * stationnement) sont facultatifs : on enregistre ce que la flotte a.
     */
    public record VehiculeCreate(
            @NotBlank @Size(max = 40) String numero,
            @NotBlank @Size(max = 40) String type,
            @Size(max = 40) String immatriculation,
            @PositiveOrZero Integer capacitePoidsGrammes,
            @Size(max = 40) String couleur,
            @Size(max = 300) String photoRef,
            @Size(max = 120) String carteGrise,
            @Size(max = 120) String vignette,
            @Size(max = 200) String stationnement,
            UUID livreurId,
            UUID partenaireId,
            // Documents téléversés (documentId media-service), facultatifs.
            @Size(max = 80) String carteGriseRef,
            @Size(max = 80) String vignetteRef,
            @Size(max = 80) String stationnementRef) {
    }

    /** Modifier un véhicule (mêmes champs de fiche que la création). */
    public record VehiculeUpdate(
            @NotBlank @Size(max = 40) String numero,
            @NotBlank @Size(max = 40) String type,
            @Size(max = 40) String immatriculation,
            @PositiveOrZero Integer capacitePoidsGrammes,
            @Size(max = 40) String couleur,
            @Size(max = 300) String photoRef,
            @Size(max = 120) String carteGrise,
            @Size(max = 120) String vignette,
            @Size(max = 200) String stationnement,
            UUID livreurId,
            @Size(max = 80) String carteGriseRef,
            @Size(max = 80) String vignetteRef,
            @Size(max = 80) String stationnementRef) {
    }
}
