package com.restart.geo_service.dto.response;

/**
 * Une unité administrative pour le picker en cascade (Région → Cercle → Commune).
 * La géométrie n'est JAMAIS incluse (trop lourde) : l'aperçu passe par
 * {@code GET /geo/unites/{id}/contour}, et la zone finale par l'union côté serveur.
 */
public record UniteResponse(
        String id,
        String paysCode,
        int position,
        String nom,
        String parentId) {
}
