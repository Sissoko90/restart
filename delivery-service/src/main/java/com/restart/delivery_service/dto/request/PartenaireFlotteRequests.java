package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.Email;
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

    /**
     * Modifier un livreur du partenaire. Son compte n'est jamais modifié.
     *
     * <p>Le partenaire entretient les champs OPÉRATIONNELS / de contact de SON
     * livreur (nom, prénom, téléphone, e-mail, capacité, véhicule). Les champs
     * d'IDENTITÉ / KYC — numéro de pièce, numéro de permis, et les documents
     * (pièce, permis, photo) — restent du ressort de l'ADMIN : les exposer ici
     * laisserait un partenaire auto-certifier un permis (pour débloquer
     * l'affectation d'une voiture) ou pointer un document d'autrui. Ces colonnes
     * ne figurent donc pas dans l'UPDATE partenaire (préservées telles quelles).
     * {@code partenaireId} et {@code typePrestation} restent, eux aussi, imposés
     * par le serveur (cf. l'en-tête de cette classe).
     */
    public record MajLivreurDuPartenaire(
            @NotBlank @Size(max = 200) String nom,
            @Size(max = 200) String prenom,
            @Size(max = 40) String telephone,
            @Email @Size(max = 100) String email,
            UUID zoneBaseId,
            @PositiveOrZero Integer capaciteMax,
            UUID vehiculeId) {
    }

    /**
     * Enregistrer ou modifier un véhicule du partenaire (mêmes champs).
     *
     * <p>Les {@code *Ref} sont des documentId (media-service) que le partenaire
     * TÉLÉVERSE — scans de la carte grise, de la vignette, du justificatif de
     * stationnement — pour validation par l'admin. Le partenaire ne saisit PAS les
     * numéros de certification (établis par l'admin) : seules les références de
     * pièces transitent ici.
     */
    public record VehiculeDuPartenaire(
            @NotBlank @Size(max = 40) String type,
            @Size(max = 40) String immatriculation,
            @PositiveOrZero Integer capacitePoidsGrammes,
            UUID livreurId,
            @Size(max = 80) String carteGriseRef,
            @Size(max = 80) String vignetteRef,
            @Size(max = 80) String stationnementRef) {
    }
}
