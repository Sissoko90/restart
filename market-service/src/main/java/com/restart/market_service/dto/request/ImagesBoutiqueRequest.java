package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Size;

/**
 * Mise à jour des SEULES images d'une boutique (logo, couverture).
 *
 * <h2>Pourquoi un endpoint à part, et non la modification complète</h2>
 *
 * La modification complète ({@link CreationBoutiqueRequest}) exige nom, RCCM, NIF
 * et une description d'au moins vingt caractères. Lier l'enregistrement d'un logo
 * à ces règles produisait un défaut concret : un vendeur dont la description est
 * trop courte ne pouvait pas enregistrer son logo, et l'image « disparaissait »
 * au rechargement parce qu'elle n'avait jamais été persistée.
 *
 * <p>Une image se dépose et se voit AUSSITÔT : elle mérite son propre
 * enregistrement, immédiat, sans redemander le reste du dossier.
 *
 * <p>Chaque champ est un identifiant de document media-service, ou {@code null}
 * pour retirer l'image. Changer une image ne renvoie PAS en modération (seules
 * les pièces RCCM/NIF le font).
 */
public record ImagesBoutiqueRequest(
        @Size(max = 64, message = "Identifiant de logo invalide")
        String logoDocumentId,

        @Size(max = 64, message = "Identifiant de couverture invalide")
        String couvertureDocumentId) {
}
