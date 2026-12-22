package com.restart.geo_service.dto.response;

/**
 * Configuration de fond de carte servie au frontend.
 *
 * <p>Le moteur de rendu (MapLibre) reste le même quel que soit le fournisseur :
 * on ne transmet QUE des gabarits de tuiles raster {@code {z}/{x}/{y}} et des
 * attributions. Le frontend garde son architecture à deux fonds (plan +
 * satellite, bascule par visibilité de couche), ses contours de pays et ses
 * zones — rien à réimplémenter quand l'exploitant change de fournisseur.
 *
 * <p>Pourquoi raster et pas vectoriel : un style vectoriel imposerait du code de
 * rendu nouveau côté frontend à chaque fournisseur, ce qui contredit l'objectif
 * (« basculer sans rien réimplémenter »). Le fournisseur {@code custom} couvre
 * tout cas particulier via une URL brute (proxy maison, clé incluse).
 *
 * <p>Note sécurité : une clé de tuiles voyage forcément jusqu'au navigateur
 * (c'est lui qui télécharge les tuiles). Ces clés se protègent par restriction
 * de referrer/domaine chez le fournisseur, pas en les cachant. La clé du
 * GÉOCODEUR, elle, reste au serveur (geo-service fait proxy) et n'apparaît jamais
 * ici.
 *
 * @param fournisseur          nom du fournisseur actif (osm, maptiler, google, custom)
 * @param tuilesPlan           gabarit XYZ du fond « plan »
 * @param attributionPlan      mention légale du fond « plan »
 * @param tuilesSatellite      gabarit XYZ du fond « satellite »
 * @param attributionSatellite mention légale du fond « satellite »
 */
public record CarteConfigResponse(
        String fournisseur,
        String tuilesPlan,
        String attributionPlan,
        String tuilesSatellite,
        String attributionSatellite) {
}
