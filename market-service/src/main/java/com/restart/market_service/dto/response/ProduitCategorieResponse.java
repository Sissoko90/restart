package com.restart.market_service.dto.response;

import java.util.UUID;

/**
 * La PROJECTION la plus mince d'un produit : son identifiant et sa categorie.
 *
 * <h2>Pourquoi une projection, et non {@code ProduitResponse}</h2>
 *
 * analytics-service pre-calcule des classements de popularite a partir
 * d'evenements clients. Deux besoins en decoulent, tous deux hors du chemin
 * requete : VALIDER qu'un identifiant de produit soumis par un client existe
 * vraiment (un client peut forger des UUID et les pousser dans un classement),
 * et DERIVER la categorie d'un produit de sa fiche market plutot que de la
 * croire sur parole de l'evenement.
 *
 * <p>Cette surface ne porte donc NI nom, NI prix, NI photo, NI etat de
 * visibilite : deux UUID suffisent. Elle n'enrichit rien (pas d'appel media) et
 * ne filtre PAS par la portee — c'est volontaire et borne : un produit present
 * ici n'est pas pour autant « visible », il EXISTE. La reco revalide de toute
 * facon la visibilite a la lecture via {@code /produits/visibles} (portee
 * resolue par market). Ne jamais elargir ce contrat a des champs lisibles sans
 * repasser par cette decision.
 *
 * @param produitId  l'identifiant du produit
 * @param categorieId sa categorie, ou {@code null} si le produit n'en a pas
 */
public record ProduitCategorieResponse(UUID produitId, UUID categorieId) {
}
