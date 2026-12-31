package com.restart.analytics_service.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Une liste de recommandations, avec sa tracabilite.
 *
 * <p>{@code modeleVersion}, {@code requeteId} et {@code valideJusqua} ne sont pas
 * decoratifs : ils permettent d'attribuer un clic reco a la liste qui l'a produit
 * (via l'evenement {@code RecommendationClicked}), de mesurer un modele et de
 * dire au client combien de temps il peut garder la liste.
 *
 * @param items        les produits recommandes, du plus pertinent au moins
 * @param explication  pourquoi cette liste (« populaire dans cette categorie »)
 * @param modeleVersion la version du modele qui a produit la liste
 * @param requeteId    identifiant unique de CETTE reponse (attribution du clic)
 * @param valideJusqua jusqu'a quand la liste reste servie (cache client)
 */
public record RecommandationResponse(
        List<Item> items,
        String explication,
        String modeleVersion,
        String requeteId,
        Instant valideJusqua) {

    /**
     * Un produit recommande, DEJA enrichi par market.
     *
     * <h2>Pourquoi la carte complete, et non le seul identifiant</h2>
     *
     * Rendre un identifiant seul obligerait le front a un appel par produit pour
     * afficher un rail — un N+1 cote client. market a deja revalide la visibilite
     * ET compose la carte (nom, prix, photo) en un seul appel ; on la transmet
     * telle quelle. Le front reutilise sa carte produit existante.
     *
     * <p>Les champs viennent de la carte market, {@code score} du classement de
     * popularite (comparatif, non normalise).
     *
     * @param produitId le produit (revalide visible aupres de market)
     * @param score     le score de popularite (comparatif, non normalise)
     */
    public record Item(
            UUID produitId,
            double score,
            String nom,
            Long prix,
            String devise,
            UUID boutiqueId,
            String boutiqueNom,
            String image,
            BigDecimal note,
            Integer nombreAvis) {
    }
}
