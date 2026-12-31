package com.restart.geo_service.service;

import com.restart.geo_service.dto.response.CarteConfigResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Service;

/**
 * Résout le fournisseur de fond de carte en gabarits de tuiles, servis au
 * frontend par {@code /geo/carte/config}.
 *
 * <h2>Pourquoi ici, et pas dans un {@code VITE_*}</h2>
 *
 * Une variable {@code VITE_*} est figée au BUILD du frontend : la changer impose
 * de reconstruire et redéployer le bundle. En posant le choix côté serveur, on
 * bascule de fournisseur par configuration, sans toucher au frontend.
 *
 * <h2>{@code @RefreshScope} : bascule à chaud</h2>
 *
 * Changer de fournisseur est un interrupteur d'exploitation (les tuiles d'un
 * fournisseur tombent → on bascule sur un autre sans coupure). Le bean est donc
 * {@code @RefreshScope} : {@code POST /actuator/refresh} (réservé ADMIN) recrée
 * le bean, qui relit la config — voir {@code RechargementAChaud} dans
 * platform-commons. Le bean est sans état, le recréer ne coûte rien.
 *
 * <h2>Les gabarits des trois fournisseurs sont câblés MAINTENANT</h2>
 *
 * {@code osm} (sans clé, défaut), {@code maptiler} et {@code google} ont leurs
 * gabarits ici ; basculer = poser {@code carte.fournisseur} et, le cas échéant,
 * la clé. {@code custom} prend des URL brutes ({@code carte.plan-url} /
 * {@code carte.satellite-url}) — l'échappatoire pour n'importe quel fournisseur,
 * y compris via un proxy maison. Rien à réimplémenter plus tard.
 *
 * <h2>Repli sûr</h2>
 *
 * Si un fournisseur à clé est demandé sans clé (ou {@code custom} sans URL), on
 * REVIENT à OSM en journalisant : le fond ne casse jamais sur une config
 * incomplète. Le fond de carte n'est pas sur le chemin de l'argent, mais une
 * carte muette dégraderait la saisie d'adresse — le repli l'évite.
 */
@Service
@RefreshScope
public class CarteConfigService {

    private static final Logger log = LoggerFactory.getLogger(CarteConfigService.class);

    // --- Gabarits et attributions par fournisseur (raster XYZ) ---
    private static final String OSM_PLAN = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
    private static final String ESRI_SAT =
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}";
    private static final String ESRI_SAT_ATTR = "Imagerie © Esri, Maxar, Earthstar Geographics";

    private final String fournisseur;
    private final String maptilerCle;
    private final String googleCle;
    private final String planUrlCustom;
    private final String satelliteUrlCustom;
    private final String attributionCustom;
    // Attributions HTML sourcées de la config (carte.*-attribution) : le balisage
    // de licence (lien OSM/MapTiler) est une DONNÉE servie au client carto et
    // rendue par son contrôle d'attribution, pas un corps composé en Java (cf
    // AucunCorpsHtmlEnJavaTest). Repli en TEXTE BRUT (sans balise) si la config
    // est absente, pour ne jamais perdre l'attribution imposée par la licence.
    private final String osmAttribution;
    private final String maptilerAttribution;

    public CarteConfigService(
            @Value("${carte.fournisseur:osm}") String fournisseur,
            @Value("${carte.maptiler-cle:}") String maptilerCle,
            @Value("${carte.google-cle:}") String googleCle,
            @Value("${carte.plan-url:}") String planUrlCustom,
            @Value("${carte.satellite-url:}") String satelliteUrlCustom,
            @Value("${carte.attribution:}") String attributionCustom,
            @Value("${carte.plan-attribution:}") String osmAttribution,
            @Value("${carte.maptiler-attribution:}") String maptilerAttribution) {
        this.fournisseur = fournisseur == null ? "osm" : fournisseur.trim().toLowerCase();
        this.maptilerCle = maptilerCle == null ? "" : maptilerCle.trim();
        this.googleCle = googleCle == null ? "" : googleCle.trim();
        this.planUrlCustom = planUrlCustom == null ? "" : planUrlCustom.trim();
        this.satelliteUrlCustom = satelliteUrlCustom == null ? "" : satelliteUrlCustom.trim();
        this.attributionCustom = attributionCustom == null ? "" : attributionCustom.trim();
        this.osmAttribution = (osmAttribution == null || osmAttribution.isBlank())
                ? "© OpenStreetMap" : osmAttribution.trim();
        this.maptilerAttribution = (maptilerAttribution == null || maptilerAttribution.isBlank())
                ? "© MapTiler © OpenStreetMap" : maptilerAttribution.trim();
    }

    /** Le fond de carte à utiliser, selon le fournisseur configuré. */
    public CarteConfigResponse config() {
        return switch (fournisseur) {
            case "maptiler" -> maptiler();
            case "google" -> google();
            case "custom" -> custom();
            default -> osm();
        };
    }

    private CarteConfigResponse osm() {
        return new CarteConfigResponse("osm", OSM_PLAN, osmAttribution, ESRI_SAT, ESRI_SAT_ATTR);
    }

    private CarteConfigResponse maptiler() {
        if (maptilerCle.isBlank()) {
            log.warn("carte.fournisseur=maptiler mais carte.maptiler-cle absente : repli sur OSM");
            return osm();
        }
        String plan = "https://api.maptiler.com/maps/streets-v2/256/{z}/{x}/{y}.png?key=" + maptilerCle;
        String sat = "https://api.maptiler.com/maps/satellite/256/{z}/{x}/{y}.jpg?key=" + maptilerCle;
        return new CarteConfigResponse("maptiler", plan, maptilerAttribution, sat, maptilerAttribution);
    }

    private CarteConfigResponse google() {
        // Gabarit XYZ raster Google. En production, viser une source autorisée
        // (Google Map Tiles API) ou un proxy maison déclaré en `custom` ; une clé
        // éventuelle est portée par l'URL. Sans endpoint dédié, on passe par le
        // gabarit public lyrs=m (plan) / lyrs=s (satellite).
        String suffixe = googleCle.isBlank() ? "" : "&key=" + googleCle;
        String plan = "https://mt0.google.com/vt/lyrs=m&x={x}&y={y}&z={z}" + suffixe;
        String sat = "https://mt0.google.com/vt/lyrs=s&x={x}&y={y}&z={z}" + suffixe;
        String attr = "© Google";
        return new CarteConfigResponse("google", plan, attr, sat, attr);
    }

    private CarteConfigResponse custom() {
        if (planUrlCustom.isBlank()) {
            log.warn("carte.fournisseur=custom mais carte.plan-url absente : repli sur OSM");
            return osm();
        }
        // Satellite custom facultatif : à défaut, on garde l'imagerie Esri.
        String sat = satelliteUrlCustom.isBlank() ? ESRI_SAT : satelliteUrlCustom;
        String satAttr = satelliteUrlCustom.isBlank() ? ESRI_SAT_ATTR : attributionCustom;
        String planAttr = attributionCustom.isBlank() ? osmAttribution : attributionCustom;
        return new CarteConfigResponse("custom", planUrlCustom, planAttr, sat, satAttr);
    }
}
