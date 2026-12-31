package com.restart.analytics_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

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
 *
 * <h2>Pourquoi {@code zone} est bornee</h2>
 *
 * La zone devient un suffixe de cle Redis ({@code populaire:zone:{zone}}) et un
 * axe de classement : une chaine libre non bornee laisserait un client consentant
 * creer autant de cles que de valeurs distinctes (pollution) ou y glisser des
 * separateurs. On borne donc longueur ET format (lettres, chiffres, espace, point,
 * tiret, souligne — jamais de {@code :}). {@code sessionId} est borne en longueur
 * pour les memes raisons de stockage.
 */
public record EvenementRequest(
        @NotBlank String type,
        UUID produitId,
        UUID categorieId,
        UUID boutiqueId,
        @Size(max = 64) @Pattern(regexp = "^[\\p{L}\\p{N} ._-]*$",
                message = "zone : lettres, chiffres, espace, point, tiret ou souligne")
        String zone,
        @Size(max = 128) String sessionId,
        Instant occurredAt,
        Map<String, Object> payload) {
}
