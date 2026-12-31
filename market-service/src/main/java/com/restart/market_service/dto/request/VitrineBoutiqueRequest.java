package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Size;

/**
 * Mise a jour de l'IDENTITE DE VITRINE d'une boutique (histoire, reseaux, video).
 *
 * <h2>Pourquoi un endpoint a part, comme les images</h2>
 *
 * La modification complete ({@link CreationBoutiqueRequest}) exige nom, RCCM,
 * NIF et une description longue, et un changement de RCCM/NIF renvoie en
 * moderation. Ces champs de vitrine n'ont rien a voir avec le dossier : ils se
 * modifient aussitot, sans re-moderation, exactement comme le logo. Les lier au
 * PUT complet nullifierait ces champs des qu'on enregistre autre chose.
 *
 * <p>Tous optionnels (une chaine vide efface). {@code videoUrl} n'est accepte
 * que pour un hote YouTube/Vimeo (verifie par le service).
 */
public record VitrineBoutiqueRequest(
        @Size(max = 4000, message = "L'histoire ne peut depasser 4000 caracteres")
        String histoire,

        @Size(max = 500) String siteWeb,
        @Size(max = 500) String facebook,
        @Size(max = 500) String instagram,
        @Size(max = 40) String whatsapp,

        @Size(max = 500, message = "Le lien video ne peut depasser 500 caracteres")
        String videoUrl) {
}
