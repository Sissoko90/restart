package com.restart.geo_service.dto.request;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

/**
 * Création d'une adresse. {@code niveaux} = valeurs des niveaux administratifs
 * du pays, clé = position du niveau (en texte), p.ex. {@code {"1":"Bamako"}}.
 * La validation (niveaux obligatoires) est faite côté service, pilotée par la
 * configuration du pays — pas par des contraintes codées en dur.
 */
public record AdresseRequest(
        @NotBlank(message = "Le pays est requis") String paysCode,
        Map<String, String> niveaux,
        String ligne,
        String repere,
        Double latitude,
        Double longitude,
        String destinataire,
        String telephone,
        Boolean parDefaut) {
}
