package com.restart.analytics_service.eventcatalog;

import java.util.List;
import java.util.Optional;

/**
 * Le catalogue FERME des types d'evenements comportementaux acceptes a
 * l'ingestion.
 *
 * <h2>Pourquoi un catalogue ferme</h2>
 *
 * Un type inconnu est REJETE (400) et non stocke : l'ingestion est le point
 * d'entree d'un client (le front), et une liste ouverte laisserait n'importe
 * quelle chaine s'ecrire en base, diluant les classements et ouvrant une surface
 * d'abus. Chaque type declare ses champs requis — la validation vit ICI, en un
 * seul detenteur, et non eparpillee dans le controleur.
 *
 * <h2>Ce qui n'est JAMAIS un evenement d'ingestion</h2>
 *
 * Un achat. Les faits d'achat viennent exclusivement de {@code order.paid}
 * (Kafka), jamais du front : aucun type d'achat ne figure donc ici.
 */
public enum TypeEvenement {

    /** Consultation d'une fiche produit. Requiert le produit. */
    PRODUCT_VIEWED("ProductViewed", true, List.of()),

    /** Ajout au panier. Requiert le produit. */
    PRODUCT_ADDED_TO_CART("ProductAddedToCart", true, List.of()),

    /** Recherche avec resultats. Requiert le terme recherche (payload). */
    SEARCH_PERFORMED("SearchPerformed", false, List.of("terme")),

    /** Recherche sans resultat (signal de manque de catalogue). Requiert le terme. */
    SEARCH_NO_RESULTS("SearchNoResults", false, List.of("terme")),

    /** Clic sur une recommandation. Requiert le produit clique. */
    RECOMMENDATION_CLICKED("RecommendationClicked", true, List.of());

    /** Le libelle public tel que le front l'envoie (sensible a la casse). */
    private final String libelle;
    /** Le produit est-il un champ structure requis ? */
    private final boolean produitRequis;
    /** Les cles requises dans le payload libre. */
    private final List<String> clesPayloadRequises;

    TypeEvenement(String libelle, boolean produitRequis, List<String> clesPayloadRequises) {
        this.libelle = libelle;
        this.produitRequis = produitRequis;
        this.clesPayloadRequises = clesPayloadRequises;
    }

    public String libelle() {
        return libelle;
    }

    public boolean produitRequis() {
        return produitRequis;
    }

    public List<String> clesPayloadRequises() {
        return clesPayloadRequises;
    }

    /** Resout un libelle en type, ou vide si inconnu (le controleur rejette alors en 400). */
    public static Optional<TypeEvenement> parLibelle(String libelle) {
        if (libelle == null) {
            return Optional.empty();
        }
        for (TypeEvenement t : values()) {
            if (t.libelle.equals(libelle)) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }
}
