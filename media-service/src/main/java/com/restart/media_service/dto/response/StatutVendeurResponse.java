package com.restart.media_service.dto.response;

import java.util.List;

/**
 * L'état des pièces EXIGÉES pour devenir vendeur (ouvrir une boutique).
 *
 * <p>La liste des pièces n'est pas codée en dur : ce sont les affectations
 * {@code mandatory=true} du rôle MERCHANT (le « contexte vendeur »). Ajouter une
 * pièce obligatoire à MERCHANT l'ajoute donc automatiquement ici, côté dossier
 * comme côté blocage d'ouverture.
 *
 * <p>{@code pret} est vrai quand toutes les pièces obligatoires sont SOUMISES
 * (déposées) — l'approbation vient ensuite, pendant la modération.
 */
public record StatutVendeurResponse(boolean pret, List<PieceVendeur> pieces) {

    /** Une pièce exigée et son état de dépôt. */
    public record PieceVendeur(String code, String libelle, boolean requiertNumero, boolean soumise) {
    }
}
