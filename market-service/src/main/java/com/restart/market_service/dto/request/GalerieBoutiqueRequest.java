package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Remplacement COMPLET de la galerie d'affiches d'une boutique.
 *
 * <p>La liste donne l'etat voulu, dans l'ordre d'affichage : le service efface
 * puis reecrit, comme la galerie d'un produit. Chaque entree est un identifiant
 * de document media-service (type {@code IMAGE_BOUTIQUE}). Bornee a huit : une
 * vitrine n'est pas un album.
 */
public record GalerieBoutiqueRequest(
        @Size(max = 8, message = "Huit affiches au maximum")
        List<@Size(max = 64) String> documentIds) {
}
