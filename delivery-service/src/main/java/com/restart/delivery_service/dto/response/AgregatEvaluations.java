package com.restart.delivery_service.dto.response;

/**
 * La projection brute de l'agrégat SQL des évaluations d'un livreur : le nombre
 * d'avis et les moyennes (nulles quand il n'y a aucun avis — AVG sur un ensemble
 * vide). Mappée depuis les ALIAS de la requête d'agrégat ; convertie ensuite en
 * {@link EvaluationResponses.ResumeEvaluations} (BigDecimal arrondis) par le service.
 */
public record AgregatEvaluations(
        Long nombre,
        Double globale,
        Double proprete,
        Double satisfaction,
        Double delai,
        Double habillement) {}
