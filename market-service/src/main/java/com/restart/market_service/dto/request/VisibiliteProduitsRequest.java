package com.restart.market_service.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Une demande de REVALIDATION de visibilite, venue d'analytics-service.
 *
 * <h2>L'appelant ne transmet qu'un identifiant de compte (ou rien)</h2>
 *
 * Comme {@code ReservationStockRequest}, il n'annonce ni pays, ni boutique, ni
 * qualite de professionnel : market les RESOUT lui-meme par
 * {@code ResolveurDePortee.pourLeCompteOuAnonyme}. C'est la meme regle de
 * securite — laisser l'appelant annoncer sa portee lui permettrait d'elargir ce
 * qu'il voit.
 *
 * <p>{@code authUserId} peut etre absent : un rail de recommandation peut etre
 * servi a un VISITEUR sans compte, et la vitrine est publique. Un identifiant
 * vide resout alors la portee anonyme (pays par defaut), jamais une erreur.
 *
 * @param authUserId le compte demandeur, ou {@code null}/vide pour l'anonyme
 * @param produitIds les candidats a revalider, bornes a 200 (un rail reste court)
 */
public record VisibiliteProduitsRequest(
        String authUserId,
        @NotEmpty @Size(max = 200) List<UUID> produitIds) {
}
