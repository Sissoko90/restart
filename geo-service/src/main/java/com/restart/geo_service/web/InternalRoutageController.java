package com.restart.geo_service.web;

import com.restart.geo_service.dto.request.MatriceRequest;
import com.restart.geo_service.dto.response.MatriceResponse;
import com.restart.geo_service.service.RoutageService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Matrice distance/temps pour un appel de SERVICE À SERVICE.
 *
 * <h2>Pourquoi un jumeau interne de {@code /geo/matrice}</h2>
 *
 * delivery-service aura besoin de matrices en lot (affectation de courses,
 * ordonnancement) sans JWT d'acheteur à présenter. Comme pour
 * {@code /internal/geo/livraison}, {@code /internal/**} n'est routé par aucune
 * passerelle et n'est autorisé que par le secret partagé, vérifié en amont par
 * {@code AutorisationInterne} ({@code SecurityConfig} le câble déjà). D'où
 * l'absence de {@code @PreAuthorize} : l'autorisation est posée au niveau de la
 * chaîne de filtres, pas sur la méthode.
 *
 * <h2>Même calcul, une seule source de vérité</h2>
 *
 * On délègue au MÊME {@link RoutageService#matrice} que le chemin public : la
 * distance vue par l'acheteur et celle utilisée par delivery sortent du même
 * calcul.
 */
@RestController
@RequestMapping("/internal/geo")
@RequiredArgsConstructor
public class InternalRoutageController {

    private final RoutageService routageService;

    @PostMapping("/matrice")
    public Mono<MatriceResponse> matrice(@RequestBody MatriceRequest requete) {
        return routageService.matrice(requete);
    }
}
