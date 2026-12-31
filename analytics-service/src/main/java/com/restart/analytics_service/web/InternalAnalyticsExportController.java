package com.restart.analytics_service.web;

import com.restart.analytics_service.export.AnalyticsExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/**
 * Fragment d'export RGPD detenu par analytics-service. Appel de service a service
 * (auth-service orchestre), non route par la passerelle, protege par le secret
 * interne ({@code X-Internal-Secret}, verifie par {@code GatewayAccessWebFilter}).
 */
@RestController
@RequestMapping("/internal/export")
@RequiredArgsConstructor
@Tag(name = "Interne", description = "Appels de service a service. Non route par la passerelle.")
public class InternalAnalyticsExportController {

    private final AnalyticsExportService exportService;

    @GetMapping("/{subjectId}")
    @Operation(summary = "Evenements et faits d'achat de la personne (export RGPD)")
    public Mono<JsonNode> exporter(@PathVariable String subjectId) {
        return exportService.exporter(subjectId);
    }
}
