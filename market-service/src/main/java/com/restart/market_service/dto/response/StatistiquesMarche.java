package com.restart.market_service.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Statistiques RÉELLES de la place de marché, agrégées depuis les tables
 * {@code boutique}, {@code produit} et {@code avis}.
 *
 * <h2>Des décomptes, par statut de modération</h2>
 *
 * Ce qui compte pour l'exploitation, c'est ce qui ATTEND une décision :
 * {@code boutiquesEnAttente}, {@code produitsEnModeration},
 * {@code avisEnModeration}. Les totaux donnent l'échelle. Aucun chiffre n'est
 * inventé, aucune donnée personnelle ne sort — des nombres et des statuts.
 *
 * <p>{@code boutiquesParJour} est une vraie série ({@code GROUP BY} sur
 * {@code created_at}) : les nouvelles boutiques jour par jour.
 *
 * @param boutiquesTotal      nombre total de boutiques
 * @param boutiquesEnAttente  boutiques en attente de validation ({@code EN_ATTENTE})
 * @param produitsTotal       nombre total d'articles
 * @param produitsEnModeration articles en attente de modération
 * @param avisTotal           nombre total d'avis
 * @param avisEnModeration    avis en attente de modération
 * @param fenetreJours        largeur de la fenêtre de la série, en jours
 * @param boutiquesParStatut  nombre de boutiques par statut
 * @param boutiquesParJour    nouvelles boutiques, un point par jour
 */
public record StatistiquesMarche(
        long boutiquesTotal,
        long boutiquesEnAttente,
        long produitsTotal,
        long produitsEnModeration,
        long avisTotal,
        long avisEnModeration,
        int fenetreJours,
        Map<String, Long> boutiquesParStatut,
        List<PointParJour> boutiquesParJour) {

    /** Un point d'une série quotidienne : un jour, une valeur. */
    public record PointParJour(LocalDate jour, long valeur) {
    }
}
