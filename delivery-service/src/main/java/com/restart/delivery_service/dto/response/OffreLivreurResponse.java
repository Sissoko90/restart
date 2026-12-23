package com.restart.delivery_service.dto.response;

/**
 * Une offre d'affectation telle que la voit le LIVREUR dans son portail :
 * l'offre elle-même (échéance, score, rang) ET la mission proposée (collecte,
 * destination, référence), réunies pour qu'il décide sans second appel.
 *
 * <p>On compose deux projections existantes plutôt que d'en inventer une
 * troisième : {@link AffectationResponse} porte le « quoi décider » (jusqu'à
 * quand, dans quel ordre), {@link LivraisonResponse} le « quoi livrer » (d'où,
 * vers où). Le portail affiche la mission, le bouton accepter/refuser agit sur
 * {@code offre.id}.
 */
public record OffreLivreurResponse(AffectationResponse offre, LivraisonResponse mission) {
}
