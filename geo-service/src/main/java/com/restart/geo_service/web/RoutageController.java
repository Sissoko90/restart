package com.restart.geo_service.web;

import com.restart.geo_service.dto.request.MatriceRequest;
import com.restart.geo_service.dto.response.ItineraireResponse;
import com.restart.geo_service.dto.response.MatriceResponse;
import com.restart.geo_service.service.RoutageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Distance et temps de trajet (routing). Estimation INDICATIVE — le frais de
 * livraison reste résolu par les zones ({@code /geo/livraison}), jamais par ici.
 *
 * <p>Routé par la passerelle sous {@code /api/v1/geo/**} (GET et POST), sous
 * authentification : un acheteur connecté voit une distance/un ETA ; aucune
 * donnée sensible n'est exposée.
 */
@RestController
@RequestMapping("/geo")
@RequiredArgsConstructor
@Tag(name = "Routage", description = "Distance et temps de trajet (Valhalla, repli ligne droite)")
public class RoutageController {

    private final RoutageService routageService;

    @GetMapping("/itineraire")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Distance et temps entre deux points",
            description = "Valhalla si configuré, sinon ligne droite (haversine). Indicatif.")
    public Mono<ItineraireResponse> itineraire(
            @RequestParam double origLat,
            @RequestParam double origLng,
            @RequestParam double destLat,
            @RequestParam double destLng) {
        return routageService.itineraire(origLat, origLng, destLat, destLng);
    }

    @PostMapping("/matrice")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Matrice distance/temps : chaque origine vers chaque destination")
    public Mono<MatriceResponse> matrice(@RequestBody MatriceRequest requete) {
        return routageService.matrice(requete);
    }
}
