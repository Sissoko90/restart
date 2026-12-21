package com.restart.geo_service.web;

import com.restart.geo_service.dto.response.PaysResponse;
import com.restart.geo_service.service.PaysService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Les pays ouverts et leur structure de niveaux — pour que le front compose le
 * formulaire d'adresse adapté au pays.
 */
@RestController
@RequestMapping("/geo")
@RequiredArgsConstructor
@Tag(name = "Pays", description = "Pays ouverts et hiérarchie d'adresses")
public class PaysController {

    private final PaysService paysService;

    @GetMapping("/pays")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lister les pays ouverts et leur structure de niveaux")
    public Mono<List<PaysResponse>> pays() {
        return paysService.listerActifs();
    }
}
