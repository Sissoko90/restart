package com.restart.geo_service.dto.request;

import jakarta.validation.constraints.NotBlank;

/**
 * Un niveau administratif à l'ouverture d'un pays. L'ordre dans la liste donne
 * la position (1 = le plus large).
 */
public record NiveauDemande(
        @NotBlank(message = "Le libellé du niveau est requis") String libelle,
        boolean obligatoire) {
}
