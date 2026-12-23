package com.restart.geo_service.web;

import com.restart.geo_service.dto.request.ImportReferentielRequest;
import com.restart.geo_service.service.ReferentielService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Import du référentiel administratif (contours des régions/cercles/communes),
 * réservé aux administrateurs. Un appel par niveau (position), du plus large au
 * plus fin, avec un FeatureCollection geoBoundaries. Alimente le picker de zones
 * « par unités » et l'union des contours.
 */
@RestController
@RequestMapping("/geo/admin/referentiel")
@RequiredArgsConstructor
@Tag(name = "Admin référentiel", description = "Contours administratifs par pays (geoBoundaries)")
public class AdminReferentielController {

    private final ReferentielService referentielService;

    @PostMapping("/import")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Importer un niveau d'unités administratives (FeatureCollection GeoJSON)")
    public Mono<Map<String, Integer>> importer(@Valid @RequestBody ImportReferentielRequest requete) {
        return referentielService.importer(requete).map(n -> Map.of("importes", n));
    }
}
