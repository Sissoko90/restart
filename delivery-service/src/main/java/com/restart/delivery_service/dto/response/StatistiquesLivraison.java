package com.restart.delivery_service.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Statistiques RÉELLES du module de livraison, agrégées à la requête depuis les
 * tables {@code delivery} et {@code reglement_ligne} (aucun magasin d'historique :
 * la source EST la table). Que des nombres et des statuts — aucune donnée
 * personnelle ne sort.
 *
 * <h2>Des décomptes qui disent l'exploitation</h2>
 *
 * {@code missionsParStatut} donne la répartition brute ; {@code livrees},
 * {@code enCours} et {@code enEchec} regroupent les statuts en trois familles
 * utiles au pilotage (abouties / en vol / perdues). {@code delaiMoyenMinutes} est
 * le temps moyen création → remise sur la fenêtre. {@code livreursActifs} et
 * {@code partenairesActifs} mesurent la charge instantanée (missions en vol).
 * {@code reglementsAReglerNombre} et {@code montantAReglerParDevise} exposent la
 * dette de règlement en attente, par devise (jamais sommée entre devises).
 *
 * <p>{@code missionsCreeesParJour} et {@code missionsLivreesParJour} sont deux
 * vraies séries ({@code GROUP BY} sur {@code created_at} / {@code livree_le}).
 *
 * @param missionsTotal           nombre total de missions
 * @param missionsParStatut       nombre de missions par statut
 * @param livrees                 missions abouties ({@code LIVREE} + {@code CLOTUREE})
 * @param enCours                 missions en vol ({@code AFFECTEE} + {@code COLLECTEE} + {@code EN_LIVRAISON})
 * @param enEchec                 missions perdues ({@code ECHOUEE} + {@code ANNULEE} + {@code RETOUR})
 * @param delaiMoyenMinutes       délai moyen création → remise, en minutes, sur la fenêtre
 * @param livreursActifs          livreurs portant une mission en vol
 * @param partenairesActifs       partenaires portant une mission en vol
 * @param reglementsAReglerNombre lignes de règlement en attente ({@code A_REGLER})
 * @param montantAReglerParDevise montant net à régler par devise (unités mineures)
 * @param fenetreJours            largeur de la fenêtre des séries, en jours
 * @param missionsCreeesParJour   missions créées, un point par jour
 * @param missionsLivreesParJour  missions livrées, un point par jour
 */
public record StatistiquesLivraison(
        long missionsTotal,
        Map<String, Long> missionsParStatut,
        long livrees,
        long enCours,
        long enEchec,
        long delaiMoyenMinutes,
        long livreursActifs,
        long partenairesActifs,
        long reglementsAReglerNombre,
        Map<String, Long> montantAReglerParDevise,
        int fenetreJours,
        List<PointParJour> missionsCreeesParJour,
        List<PointParJour> missionsLivreesParJour) {

    /** Un point d'une série quotidienne : un jour, une valeur. */
    public record PointParJour(LocalDate jour, long valeur) {
    }
}
