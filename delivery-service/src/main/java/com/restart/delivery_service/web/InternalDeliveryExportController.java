package com.restart.delivery_service.web;

import tools.jackson.databind.JsonNode;
import com.restart.delivery_service.export.DeliveryExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Fragment d'export RGPD détenu par delivery-service. Appel de service à service
 * (auth-service orchestre), non routé par la passerelle, protégé par le secret
 * interne ({@code X-Internal-Secret}, vérifié par {@code GatewayAccessWebFilter}).
 */
@RestController
@RequestMapping("/internal/export")
@RequiredArgsConstructor
@Tag(name = "Interne", description = "Appels de service à service. Non routé par la passerelle.")
public class InternalDeliveryExportController {

    private final DeliveryExportService exportService;

    @GetMapping("/{subjectId}")
    @Operation(summary = "Missions, profil livreur et adhésion partenaire de la personne (export RGPD)")
    public Mono<JsonNode> exporter(@PathVariable String subjectId) {
        return exportService.exporter(subjectId);
    }
}
