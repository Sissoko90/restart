package com.restart.market_service.dto.response;

import com.restart.market_service.enums.TypeDocumentBoutique;

/**
 * Une piece justificative d'une boutique, telle qu'un administrateur la voit
 * pour l'examen du dossier.
 *
 * <p>{@code url} est un lien SIGNE, temporaire, obtenu de media-service
 * (seul detenteur des binaires) : il s'affiche directement dans une balise
 * image sans en-tete d'autorisation. Il peut etre {@code null} quand le
 * document n'est pas signable (type prive, document absent, repli local
 * chiffre) — l'ecran montre alors la piece comme « non previsualisable »
 * plutot que de casser.
 */
public record DocumentBoutiqueResponse(
        TypeDocumentBoutique type,
        String documentId,
        String url) {
}
