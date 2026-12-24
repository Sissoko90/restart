package com.restart.geo_service.web;

import com.restart.geo_service.dto.response.AdresseSuggereeResponse;
import com.restart.geo_service.service.ServiceGeocodage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Autocomplétion d'adresse pour poser le point de livraison : l'utilisateur
 * tape, choisit une suggestion, la carte se recentre dessus.
 *
 * <p>Authentifié (comme tout {@code /geo/**} derrière la passerelle) : la
 * recherche d'adresse accompagne un passage en caisse, qui exige déjà un compte.
 * Le travail réel — et la raison d'un proxy plutôt qu'un appel direct du
 * navigateur — est dans {@link ServiceGeocodage}.
 */
@RestController
@RequestMapping("/geo/geocoder")
@RequiredArgsConstructor
@Tag(name = "Géocodage", description = "Autocomplétion d'adresse (proxy OSM)")
public class GeocodageController {

    private final ServiceGeocodage geocodage;

    @GetMapping("/recherche")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Suggestions d'adresse pour un texte",
            description = "q = texte tapé ; pays = filtre ISO alpha-2 ; lat/lng = centre "
                    + "courant de la carte (biais de proximité) ; lang = langue des libellés.")
    public Mono<List<AdresseSuggereeResponse>> rechercher(
            @RequestParam String q,
            @RequestParam(required = false) String pays,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) String lang) {
        return geocodage.rechercher(q, pays, lat, lng, lang);
    }
}
