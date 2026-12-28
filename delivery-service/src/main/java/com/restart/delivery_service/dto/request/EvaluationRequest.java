package com.restart.delivery_service.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * La note d'un client sur le livreur de sa course : quatre critères de 1 à 5, et
 * un commentaire facultatif. Les bornes sont validées ici (400 lisible au champ)
 * ET en base (CHECK) — la validation d'entrée ne remplace pas la garde de donnée.
 */
public record EvaluationRequest(
        @NotNull @Min(1) @Max(5) Integer proprete,
        @NotNull @Min(1) @Max(5) Integer satisfaction,
        @NotNull @Min(1) @Max(5) Integer delai,
        @NotNull @Min(1) @Max(5) Integer habillement,
        @Size(max = 1000) String commentaire) {}
