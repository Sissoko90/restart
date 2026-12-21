package com.restart.quotas_service.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.restart.quotas_service.export.QuotaExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Fragment d'export RGPD détenu par quotas-service. Appel de service à service,
 * non routé par la passerelle (voir SecurityConfig : {@code /internal/**} câblé
 * sur le secret interne pour cet endpoint).
 */
@RestController
@RequestMapping("/internal/export")
@RequiredArgsConstructor
@Tag(name = "Interne", description = "Appels de service à service. Non routé par la passerelle.")
public class InternalQuotaExportController {

    private final QuotaExportService exportService;

    @GetMapping("/{subjectId}")
    @Operation(summary = "Quota et consommation de la personne (export RGPD)")
    public Mono<JsonNode> exporter(@PathVariable String subjectId) {
        return exportService.exporter(subjectId);
    }
}
