package com.restart.market_service.dto.response;

import java.util.UUID;

/** Un noeud de l'arbre du catalogue. */
public record CategorieResponse(
        UUID id, UUID parentId, String nom, String slug,
        Integer position, Boolean actif, String icone, String couleur,
        /**
         * Reference media-service de l'image (nul si aucune). Le frontend ne
         * l'affiche pas directement ; elle sert a regrouper les signatures.
         */
        String imageDocumentId,
        /**
         * Lien SIGNE de l'image, pose APRES le mapping une fois media-service
         * interroge. Nul tant qu'il n'est pas signe (ou si pas d'image), et la
         * vitrine retombe alors sur l'icone + la teinte.
         */
        String imageUrl) {

    /**
     * Le meme noeud avec son image signee.
     *
     * <p>Le mapper ne connait que l'identifiant de document ; seule media-service
     * en fait un lien affichable. Un record etant immuable, on en recree un.
     */
    public CategorieResponse avecImage(String imageUrl) {
        return new CategorieResponse(id, parentId, nom, slug, position, actif,
                icone, couleur, imageDocumentId, imageUrl);
    }
}
