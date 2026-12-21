package com.restart.geo_service.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * Ouvre (ou reconfigure) un pays et sa hiérarchie administrative. C'est LE
 * mécanisme « ajouter un pays sans code » : un appel admin, et le pays devient
 * utilisable pour les adresses et les zones.
 */
public record OuvrirPaysRequest(
        @NotBlank(message = "Le code pays (ISO-3166-1 alpha-2) est requis") String code,
        @NotBlank(message = "Le nom du pays est requis") String nom,
        String indicatifTel,
        String devise,
        @NotEmpty(message = "Au moins un niveau administratif est requis")
        @Valid List<NiveauDemande> niveaux) {
}
