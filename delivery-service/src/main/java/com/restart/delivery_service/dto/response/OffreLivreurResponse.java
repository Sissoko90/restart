package com.restart.delivery_service.dto.response;

/**
 * Une offre d'affectation telle que la voit le LIVREUR dans son portail :
 * l'offre elle-même (échéance, score, rang) ET la mission proposée (collecte,
 * destination, référence), réunies pour qu'il décide sans second appel.
 *
 * <p>{@link AffectationResponse} porte le « quoi décider » (jusqu'à quand, dans
 * quel ordre), {@link ApercuMissionResponse} le « quoi livrer » à la maille
 * GROSSIÈRE (d'où vers quelle ville, distance, rémunération) — SANS donnée
 * personnelle de l'acheteur, car l'offre est diffusée à plusieurs candidats qui
 * n'ont pas encore pris la course. Le portail affiche cet aperçu ; le bouton
 * accepter/refuser agit sur {@code offre.id}. Les détails précis n'arrivent
 * qu'après acceptation (mission réservée au livreur affecté).
 */
public record OffreLivreurResponse(AffectationResponse offre, ApercuMissionResponse mission) {
}
