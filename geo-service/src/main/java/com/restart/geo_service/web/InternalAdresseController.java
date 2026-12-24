package com.restart.geo_service.web;

import com.restart.geo_service.dto.response.AdresseAutoriteResponse;
import com.restart.geo_service.service.AdresseService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Lecture d'une adresse du carnet pour un appel de SERVICE À SERVICE
 * (order-service, au moment de FACTURER le frais). Comme {@code /internal/geo/
 * livraison}, {@code /internal/**} n'est routé par aucune passerelle et n'est
 * autorisé que par le secret partagé ({@code AutorisationInterne}) — d'où
 * l'absence de {@code @PreAuthorize}.
 *
 * <p>But sécurité : le point TARIFÉ vient de l'adresse stockée (vérifiée comme
 * appartenant à l'acheteur), pas de coordonnées librement posées dans le corps
 * du passage en caisse.
 */
@RestController
@RequestMapping("/internal/geo")
@RequiredArgsConstructor
public class InternalAdresseController {

    private final AdresseService adresseService;

    @GetMapping("/adresses/{id}")
    public Mono<AdresseAutoriteResponse> adresse(
            @PathVariable String id,
            @RequestParam String authUserId) {
        return adresseService.pourAutorite(authUserId, id);
    }
}
