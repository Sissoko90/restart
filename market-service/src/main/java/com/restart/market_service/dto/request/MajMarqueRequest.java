package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Size;

/**
 * La mise a jour d'une marque par l'administration.
 *
 * <p>Comme {@link CreationMarqueRequest}, mais le nom n'est pas obligatoire : un
 * nom vide laisse le libelle en place (le slug ne change de toute facon jamais,
 * une URL indexee ne doit pas mourir sur une correction). Les champs de vitrine
 * sont remplaces (une chaine vide efface). Les liens sont valides strictement.
 */
public record MajMarqueRequest(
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
