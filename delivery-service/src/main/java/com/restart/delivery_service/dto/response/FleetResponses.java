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
            String telephone,
            boolean actif,
            String typePrestation,
            UUID partenaireId,
            UUID zoneBaseId,
            Integer capaciteMax,
            Integer chargeCourante,
            UUID vehiculeId,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    /** Un véhicule de la flotte. */
    public record Vehicule(
            UUID id,
            UUID livreurId,
            UUID partenaireId,
            String type,
            String immatriculation,
            Integer capacitePoidsGrammes,
            boolean actif,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }
}
