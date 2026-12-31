package com.restart.market_service.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Une demande de PROJECTION produit -> categorie, venue d'analytics-service.
 *
 * <h2>Ni portee, ni compte</h2>
 *
 * Contrairement a {@code VisibiliteProduitsRequest}, cette demande ne porte
 * aucun {@code authUserId} : elle ne resout pas de portee et ne filtre pas la
 * visibilite. Elle sert a VALIDER l'existence d'identifiants (contre des UUID
 * forges par un client) et a DERIVER la categorie d'un produit — jamais a lire
 * un champ sensible. La reponse ({@code ProduitCategorieResponse}) n'expose que
 * deux UUID.
 *
 * @param produitIds les candidats a projeter, bornes a 200 (meme plafond que la
 *                   revalidation de visibilite) ; un lot plus large doit etre
 *                   decoupe par l'appelant
 */
public record ProjectionCategoriesRequest(
        @NotEmpty @Size(max = 200) List<UUID> produitIds) {
}
