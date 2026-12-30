package com.restart.analytics_service.dto.request;

import jakarta.validation.constraints.NotBlank;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Un evenement comportemental poste par le front.
 *
 * <p>L'identite n'est PAS dans le corps : le sujet est derive du JWT (subject)
 * puis pseudonymise cote serveur. Un client ne declare donc jamais pour qui il
 * emet — c'est une regle de securite (meme principe qu'order-service qui ne laisse
 * pas l'appelant annoncer sa portee).
 *
 * @param type       le libelle du catalogue (ProductViewed, SearchPerformed, ...)
 * @param produitId  le produit concerne (requis pour certains types)
 * @param categorieId la categorie (pour les classements par categorie)
 * @param boutiqueId la boutique
 * @param zone       la zone geographique (pour les classements par zone)
 * @param sessionId  identifiant de session cote client (jamais un identifiant de personne)
 * @param occurredAt instant de l'evenement cote client ; defaut = maintenant si nul
 * @param payload    attributs libres (ex. terme de recherche)
 */
public record EvenementRequest(
        @NotBlank String type,
        UUID produitId,
        UUID categorieId,
        UUID boutiqueId,
        String zone,
        String sessionId,
        Instant occurredAt,
        Map<String, Object> payload) {
}
