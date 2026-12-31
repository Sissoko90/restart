package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Size;

/**
 * La correction du TEXTE d'un avis par un modérateur.
 *
 * <p>On ne corrige que le commentaire (fautes d'orthographe, formulation) : ni
 * la note, ni le statut. Corriger n'est pas décider — l'approbation reste un
 * geste séparé. {@code null} ou vide efface le commentaire.
 *
 * <p>Même borne que le dépôt public (2000), pour qu'une correction ne puisse
 * pas dépasser ce qu'un auteur aurait pu écrire.
 */
public record CorrectionAvisRequest(
        @Size(max = 2000, message = "Le commentaire ne peut dépasser 2000 caractères")
        String commentaire) {
}
