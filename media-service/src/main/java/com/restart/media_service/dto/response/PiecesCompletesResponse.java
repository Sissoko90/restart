package com.restart.media_service.dto.response;

import java.util.List;

/**
 * L'état de dépôt d'une liste de types de documents pour un utilisateur.
 *
 * <p>Réponse d'un appel de service à service : l'appelant interne a fourni la
 * liste des types qu'il exige, media dit lesquels manquent. {@code complet} est
 * vrai quand {@code manquantes} est vide.
 *
 * @param complet    tous les types demandés sont déposés
 * @param manquantes les types demandés qui ne sont pas encore déposés
 */
public record PiecesCompletesResponse(boolean complet, List<String> manquantes) {
}
