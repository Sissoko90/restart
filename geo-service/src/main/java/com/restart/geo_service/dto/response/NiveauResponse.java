package com.restart.geo_service.dto.response;

/** Un niveau administratif d'un pays, tel que le front l'affiche dans le formulaire. */
public record NiveauResponse(int position, String libelle, boolean obligatoire) {
}
