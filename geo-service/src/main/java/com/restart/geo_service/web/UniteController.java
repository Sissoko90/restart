package com.restart.geo_service.web;

import com.restart.geo_service.dto.response.UniteResponse;
import com.restart.geo_service.service.ReferentielService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * Lecture du référentiel pour le picker de zones « par unités » (cascade
 * Région → Cercle → Commune). Authentifié (l'admin s'en sert ; aucune donnée
 * sensible). La géométrie complète n'est jamais exposée : seulement les libellés,
 * et un contour SIMPLIFIÉ à la demande pour l'aperçu.
 */
@RestController
@RequestMapping("/geo/unites")
@RequiredArgsConstructor
@Tag(name = "Unités administratives", description = "Référentiel pour la définition de zones par sélection")
public class UniteController {

    private final ReferentielService referentielService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lister les unités d'un pays à une position (cascade par parent)")
    public Mono<List<UniteResponse>> lister(
            @RequestParam String paysCode,
            @RequestParam int position,
            @RequestParam(required = false) String parentId) {
        return referentielService.lister(paysCode, position, parentId);
    }

    @GetMapping("/{id}/contour")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Contour simplifié d'une unité (GeoJSON), pour l'aperçu carte")
    public Mono<JsonNode> contour(@PathVariable String id) {
        return referentielService.contour(id);
    }
}
