package com.restart.auth_service.dto.response;

import java.util.List;

/**
 * Les zones géographiques à plus forte activité, pour le tableau de bord admin.
 *
 * <h2>Deux classements, une même source</h2>
 *
 * Inscriptions et connexions sont agrégées depuis {@code authentication_logs}
 * (événements {@code REGISTER} / {@code LOGIN} réussis), groupées par pays sur
 * une fenêtre glissante. La localisation y est déposée au moment de l'événement
 * par le gateway (MaxMind) — voir {@code GatewayGeoLocationClient}.
 *
 * <h2>{@code localisationDisponible} : dire quand on ne sait pas</h2>
 *
 * En local, MaxMind ne résout pas les IP privées : les colonnes pays restent
 * nulles et les deux listes sont vides. Le drapeau {@code localisationDisponible}
 * (faux quand AUCUNE activité géolocalisée n'existe sur la fenêtre) permet à
 * l'interface d'afficher « localisation indisponible » plutôt qu'un graphe vide
 * trompeur. La même donnée nourrira plus tard analytics-service.
 *
 * @param fenetreJours         la fenêtre glissante, en jours
 * @param inscriptions         zones classées par inscriptions réussies (décroissant)
 * @param connexions           zones classées par connexions réussies (décroissant)
 * @param localisationDisponible vrai dès qu'au moins une activité est géolocalisée
 */
public record StatistiquesZones(
        int fenetreJours,
        List<ZonePoint> inscriptions,
        List<ZonePoint> connexions,
        boolean localisationDisponible) {

    /**
     * Une zone et son décompte.
     *
     * @param codePays code ISO-3166 alpha-2 (ex. {@code ML}) ; jamais nul ici
     * @param pays     libellé du pays (ex. {@code Mali}) ; peut être nul si MaxMind
     *                 n'a rendu que le code
     * @param nombre   nombre d'événements réussis sur la fenêtre
     */
    public record ZonePoint(String codePays, String pays, long nombre) {
    }
}
