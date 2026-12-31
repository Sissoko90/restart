package com.restart.geo_service.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.List;

/**
 * Création d'une zone de livraison. {@code geojson} = géométrie GeoJSON (Polygon
 * ou MultiPolygon) en WGS84, ou un objet Feature dont on prendra la géométrie.
 * La géométrie est construite en base (ST_GeomFromGeoJSON) : elle ne transite
 * jamais comme type binaire, ce qui garde l'accès 100 % réactif.
 *
 * <h2>Tarification</h2>
 *
 * {@code mode} choisit le calcul du frais (voir {@code ModeTarif}) :
 * <ul>
 *   <li>FORFAIT — {@code fraisLivraison} seul ;</li>
 *   <li>PAR_KM — {@code fraisLivraison} (base) + {@code prixKm} × distance, borné
 *       par {@code fraisMin}/{@code fraisMax} s'ils sont posés ;</li>
 *   <li>PALIERS — la grille {@code paliers} (un frais par tranche de distance).</li>
 * </ul>
 * Les champs hors du mode choisi sont ignorés ; {@code mode} nul ⇒ FORFAIT.
 */
public record ZoneRequest(
        @NotBlank(message = "Le pays est requis") String paysCode,
        @NotBlank(message = "Le nom de la zone est requis") String nom,
        /**
         * Géométrie GeoJSON — REQUISE en mode POLYGONE (dessin), ignorée en mode
         * UNITES où le serveur calcule l'union des {@code uniteIds}. La validation
         * conditionnelle est faite par le service, d'où l'absence de {@code @NotNull}.
         */
        JsonNode geojson,
        @NotNull(message = "Le frais de livraison est requis")
        @PositiveOrZero(message = "Le frais de livraison ne peut pas être négatif") BigDecimal fraisLivraison,
        String devise,
        /** FORFAIT (défaut) | PAR_KM | PALIERS. */
        String mode,
        @PositiveOrZero(message = "Le prix au kilomètre ne peut pas être négatif") BigDecimal prixKm,
        @PositiveOrZero(message = "Le frais minimum ne peut pas être négatif") BigDecimal fraisMin,
        @PositiveOrZero(message = "Le frais maximum ne peut pas être négatif") BigDecimal fraisMax,
        @Valid List<PalierRequest> paliers,
        /** POLYGONE (défaut, dessin) | UNITES (union des {@code uniteIds}). */
        String typeDefinition,
        /** Les unités sélectionnées (mode UNITES) ; la zone devient leur union. */
        List<String> uniteIds) {
}
