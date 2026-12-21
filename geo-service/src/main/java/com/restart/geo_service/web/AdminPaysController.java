package com.restart.geo_service.web;

import com.restart.geo_service.dto.request.OuvrirPaysRequest;
import com.restart.geo_service.dto.response.PaysResponse;
import com.restart.geo_service.service.PaysService;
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

/**
 * Administration des pays : OUVRIR un pays = l'ajouter (ou le reconfigurer) avec
 * sa hiérarchie. Aucun pays n'est codé en dur — tout passe par ici (ou le seed).
 */
@RestController
@RequestMapping("/geo/admin")
@RequiredArgsConstructor
@Tag(name = "Admin pays", description = "Ouverture et configuration des pays")
public class AdminPaysController {

    private final PaysService paysService;

    @PostMapping("/pays")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Ouvrir ou reconfigurer un pays et sa hiérarchie administrative")
    public Mono<PaysResponse> ouvrir(@Valid @RequestBody OuvrirPaysRequest requete) {
        return paysService.ouvrir(requete);
    }
}
