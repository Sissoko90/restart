package com.restart.order_service.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Statistiques RÉELLES sur les commandes, agrégées depuis la table
 * {@code commande}.
 *
 * <h2>Ce qui est honnête ici, et ce qui ne serait pas</h2>
 *
 * {@code caLivre} est le chiffre d'affaires des commandes <b>effectivement
 * livrées ou clôturées</b> — de l'argent entré, pas des promesses. On ne compte
 * pas une commande {@code A_PAYER} dans le CA : elle peut expirer sans jamais
 * être payée. {@code panierMoyen} se calcule sur ces mêmes commandes abouties,
 * sinon il mentirait en diluant le total par des commandes annulées.
 *
 * <p>{@code commandesParJour} et {@code caParJour} sont de vraies séries,
 * calculées par {@code GROUP BY} sur {@code created_at} — pas un historique
 * fabriqué. {@code fenetreJours} dit sur quelle largeur elles portent.
 *
 * <p>Des montants et des décomptes, jamais une identité d'acheteur : rien ici
 * n'est une donnée personnelle.
 *
 * @param total              nombre total de commandes
 * @param enAttentePaiement  commandes {@code A_PAYER} (ce qui attend une action)
 * @param caLivre            chiffre d'affaires livré/clôturé, en FCFA
 * @param panierMoyen        panier moyen sur les commandes livrées/clôturées, en FCFA
 * @param livrees            nombre de commandes livrées/clôturées
 * @param fenetreJours       largeur de la fenêtre des séries, en jours
 * @param parStatut          nombre de commandes par statut
 * @param commandesParJour   commandes passées, un point par jour
 * @param caParJour          valeur des commandes passées, un point par jour (FCFA)
 */
public record StatistiquesCommandes(
        long total,
        long enAttentePaiement,
        long caLivre,
        long panierMoyen,
        long livrees,
        int fenetreJours,
        Map<String, Long> parStatut,
        List<PointParJour> commandesParJour,
        List<PointParJour> caParJour) {

    /** Un point d'une série quotidienne : un jour, une valeur (nombre ou FCFA). */
    public record PointParJour(LocalDate jour, long valeur) {
    }
}
