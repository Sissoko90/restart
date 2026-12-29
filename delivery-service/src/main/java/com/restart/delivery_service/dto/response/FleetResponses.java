package com.restart.delivery_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Les projections de flotte, vue ADMIN. Contrairement à l'aperçu d'offre servi au
 * livreur, l'admin voit tout ce qui aide à exploiter la flotte — y compris le
 * compte rattaché ({@code authUserId}) et la charge courante. Réservé à
 * {@code /admin/**}, donc à l'administration.
 */
public final class FleetResponses {

    private FleetResponses() {
    }

    /** Un livreur, vue admin : identité, rattachement, capacité et charge. */
    public record LivreurDetail(
            UUID id,
            String authUserId,
            String nom,
            String prenom,
            String telephone,
            String email,
            String pieceIdentite,
            String pieceIdentiteRef,
            String photoProfil,
            String permis,
            String permisRef,
            boolean actif,
            boolean banni,
            String typePrestation,
            UUID partenaireId,
            UUID zoneBaseId,
            UUID boutiqueId,
            Integer capaciteMax,
            Integer chargeCourante,
            UUID vehiculeId,
            String statutValidation,
            String motifRejet,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    /** Un véhicule de la flotte, fiche complète (vue admin). */
    public record Vehicule(
            UUID id,
            UUID livreurId,
            UUID partenaireId,
            String numero,
            String type,
            String immatriculation,
            Integer capacitePoidsGrammes,
            String couleur,
            String photoRef,
            String carteGrise,
            String carteGriseRef,
            String vignette,
            String vignetteRef,
            String stationnement,
            String stationnementRef,
            boolean actif,
            String etat,
            String statutValidation,
            String motifRejet,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }
}
