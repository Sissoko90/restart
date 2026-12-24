package com.restart.geo_service.web;

import com.restart.geo_service.dto.response.FraisLivraisonResponse;
import com.restart.geo_service.service.ZoneService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Résolution du frais de livraison pour un point (géofencing). Utilisé au moment
 * du paiement : on fournit le pays et les coordonnées de l'adresse de livraison.
 */
@RestController
@RequestMapping("/geo")
@RequiredArgsConstructor
@Tag(name = "Livraison", description = "Frais de livraison résolu par zone")
public class LivraisonController {

    private final ZoneService zoneService;

    @GetMapping("/livraison")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Frais de livraison pour un point (pays + latitude/longitude)",
            description = "origineLat/origineLng (facultatifs) = position de la boutique ; requis pour "
                    + "les modes par distance (PAR_KM, PALIERS). Sans eux, on applique le forfait.")
    public Mono<FraisLivraisonResponse> frais(
            @RequestParam String paysCode,
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(required = false) Double origineLat,
            @RequestParam(required = false) Double origineLng) {
        return zoneService.resoudre(paysCode, lat, lng, origineLat, origineLng);
    }
}
