package com.restart.market_service.dto.response;

import java.time.LocalDate;
import java.util.List;

/**
 * Statistiques RÉELLES d'UNE boutique, pour le tableau de bord du vendeur.
 *
 * <p>Agrégées à la requête depuis {@code produit}, {@code produit_variante} et
 * {@code avis}, filtrées sur la boutique de l'appelant (résolue par le sujet du
 * jeton). Aucun chiffre inventé, aucune donnée personnelle — des décomptes.
 *
 * <p>Le périmètre est le CATALOGUE : articles, stock, avis. Les ventes et le
 * chiffre d'affaires vivent dans order-service et ne sont pas agrégés ici.
 *
 * @param produitsTotal        total d'articles de la boutique, tous statuts
 * @param produitsApprouves    articles approuvés (en ligne)
 * @param produitsEnModeration articles en attente de modération
 * @param produitsRejetes      articles refusés
 * @param produitsActifs       articles en vitrine ({@code actif = TRUE})
 * @param produitsInactifs     articles retirés de la vitrine
 * @param stockTotal           somme des stocks de toutes les variantes
 * @param variantesEnRupture   variantes actives à stock nul
 * @param avisTotal            total d'avis reçus sur ses articles
 * @param avisEnModeration     avis en attente de modération
 * @param noteMoyenne          moyenne des notes des avis APPROUVÉS (0 si aucun)
 * @param fenetreJours         largeur de la série, en jours
 * @param produitsParJour      nouveaux articles, un point par jour
 */
public record StatistiquesBoutique(
        long produitsTotal,
        long produitsApprouves,
        long produitsEnModeration,
        long produitsRejetes,
        long produitsActifs,
        long produitsInactifs,
        long stockTotal,
        long variantesEnRupture,
        long avisTotal,
        long avisEnModeration,
        double noteMoyenne,
        int fenetreJours,
        List<PointParJour> produitsParJour) {

    /** Un point d'une série quotidienne : un jour, une valeur. */
    public record PointParJour(LocalDate jour, long valeur) {
    }
}
