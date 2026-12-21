package com.restart.user_service.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.restart.user_service.export.UserExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Fragment d'export des données personnelles, pour l'orchestrateur RGPD.
 *
 * <p>Appel de service à service (auth-service). Non routé par la passerelle :
 * protégé par le filtre de provenance et le secret {@code X-Internal-Secret},
 * comme les autres endpoints {@code /internal/**} de ce service.
 */
@RestController
@RequestMapping("/internal/export")
@RequiredArgsConstructor
@Tag(name = "Interne", description = "Appels de service à service. Non routé par la passerelle.")
public class InternalUserExportController {

    private final UserExportService exportService;

    @GetMapping("/{subjectId}")
    @Operation(summary = "Données personnelles détenues par user-service (export RGPD)")
    public Mono<JsonNode> exporter(@PathVariable String subjectId) {
        return exportService.exporter(subjectId);
    }
}
