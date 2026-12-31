package com.restart.analytics_service.dto.response;

import java.util.List;
import java.util.UUID;

/**
 * La synthese admin : ce qu'analytics SEUL possede.
 *
 * <h2>Pourquoi analytics ne federe pas les stats des autres services</h2>
 *
 * Les stats metier (commandes, marche, livraisons, comptes) vivent dans leurs
 * services et le front les lit DIRECTEMENT a travers la passerelle, avec le jeton
 * de l'administrateur. Analytics ne peut pas les relire de service a service : ces
 * endpoints {@code /admin} ne sont pas {@code /internal} et exigent la signature
 * de la passerelle, qu'un appel inter-services ne porte pas. Il rendrait donc des
 * sections vides.
 *
 * <p>Cette synthese sert ce qu'analytics est seul a savoir : le VOLUME et la
 * NATURE des signaux comportementaux collectes (sous consentement), les faits
 * d'achat agreges, et les produits les plus populaires. C'est une valeur neuve,
 * pas un doublon.
 *
 * @param jours              la fenetre d'observation
 * @param totalEvenements    nombre d'evenements comportementaux sur la fenetre
 * @param evenementsParType  repartition par type (du plus frequent au moins)
 * @param totalAchats        nombre de faits d'achat (depuis order.paid)
 * @param totalFraisLivraison somme des frais de livraison observes (plus petite unite)
 * @param topProduits        les produits les plus populaires (classement global)
 */
public record SyntheseResponse(
        int jours,
        long totalEvenements,
        List<ComptageParType> evenementsParType,
        long totalAchats,
        long totalFraisLivraison,
        List<ProduitPopulaire> topProduits) {

    /**
     * Un produit du classement de popularite.
     *
     * @param produitId le produit
     * @param score     le score de popularite (comparatif, non normalise)
     */
    public record ProduitPopulaire(UUID produitId, double score) {
    }
}
