package com.restart.geo_service.web;

import com.restart.geo_service.dto.request.ZoneRequest;
import com.restart.geo_service.dto.response.ZoneResponse;
import com.restart.geo_service.service.ZoneService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Administration des zones de livraison (polygones + frais), réservée aux
 * administrateurs. Les zones sont tracées par pays ; le frais s'applique à tout
 * point qu'elles contiennent (voir {@code /geo/livraison}).
 */
@RestController
@RequestMapping("/geo/admin/zones")
@RequiredArgsConstructor
@Tag(name = "Admin zones", description = "Zones de livraison et frais, par pays")
public class AdminZoneController {

    private final ZoneService zoneService;

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Créer une zone de livraison (géométrie GeoJSON + frais)")
    public Mono<ZoneResponse> creer(@Valid @RequestBody ZoneRequest requete) {
        return zoneService.creer(requete);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Lister les zones (optionnellement filtrées par pays)")
    public Mono<List<ZoneResponse>> lister(@RequestParam(required = false) String pays) {
        return zoneService.lister(pays);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Éditer une zone existante (géométrie, frais, mode, unités)")
    public Mono<ZoneResponse> modifier(@PathVariable String id, @Valid @RequestBody ZoneRequest requete) {
        return zoneService.modifier(id, requete);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer une zone")
    public Mono<Void> supprimer(@PathVariable String id) {
        return zoneService.supprimer(id);
    }
}
