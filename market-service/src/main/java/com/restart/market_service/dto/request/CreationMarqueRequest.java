package com.restart.market_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * La creation d'une marque par l'administration.
 *
 * <h2>Ni le slug, ni le statut</h2>
 *
 * Le slug est derive du nom par le service (minuscules, tirets) ; l'accepter ici
 * laisserait choisir une URL deja prise ou trompeuse. La marque nait ACTIVE.
 *
 * <p>Les liens (video, reseaux) sont rendus PUBLIQUEMENT : le service les valide
 * strictement (schema http(s), hote exact en liste blanche), comme la signature
 * d'une boutique.
 */
public record CreationMarqueRequest(
        @NotBlank(message = "Le nom de la marque est requis")
        @Size(max = 160, message = "Le nom ne peut depasser 160 caracteres")
        String nom,

        @Size(max = 4000, message = "L'histoire ne peut depasser 4000 caracteres")
        String histoire,

        @Size(max = 500) String siteWeb,
        @Size(max = 500) String facebook,
        @Size(max = 500) String instagram,
        @Size(max = 40) String whatsapp,

        @Size(max = 500, message = "Le lien video ne peut depasser 500 caracteres")
        String videoUrl,

        @Size(max = 64, message = "Identifiant de logo invalide")
        String logoDocumentId,

        @Size(max = 64, message = "Identifiant de banniere invalide")
        String banniereDocumentId) {
}
