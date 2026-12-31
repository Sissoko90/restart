package com.restart.delivery_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Vue d'une livraison pour l'acheteur, le livreur ou l'admin.
 *
 * <p>Projection de l'entité, pas l'entité : les statuts et types sont des
 * chaînes (on ne couple pas le client à nos énumérations), et on ne rend que ce
 * qui sert à suivre la mission. Les instantanés de collecte et de destination
 * sont groupés pour la lisibilité.
 */
public record LivraisonResponse(
        UUID id,
        String reference,
        UUID commandeId,
        String statut,
        String origine,
        String typePrestation,
        int priorite,
        String authUserId,
        UUID boutiqueId,
        UUID livreurId,
        UUID partenaireId,
        UUID vehiculeId,
        UUID zoneId,
        Collecte collecte,
        Destination destination,
        Long distanceEstimeeM,
        Long dureeEstimeeS,
        Long tarifClient,
        Long remunerationPartenaire,
        String devise,
        Horodatages horodatages) {

    public record Collecte(String pays, String ville, String adresse,
                           Double latitude, Double longitude) {
    }

    public record Destination(String destinataire, String telephone, String pays,
                              String ville, String adresse, String commune,
                              String quartier, String repere,
                              Double latitude, Double longitude) {
    }

    public record Horodatages(LocalDateTime confirmee, LocalDateTime prete,
                              LocalDateTime affectee, LocalDateTime collectee,
                              LocalDateTime enLivraison, LocalDateTime livree,
                              LocalDateTime cloturee, LocalDateTime annulee,
                              LocalDateTime echouee, LocalDateTime retour) {
    }
}
