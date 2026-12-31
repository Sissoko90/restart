package com.restart.geo_service.dto.response;

import java.util.List;

/**
 * Un pays ouvert et sa structure de niveaux, pour que le front compose le
 * formulaire d'adresse adapté au pays, sans rien savoir en dur.
 */
public record PaysResponse(
        String code,
        String nom,
        String indicatifTel,
        String devise,
        List<NiveauResponse> niveaux) {
}
