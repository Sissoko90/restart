package com.restart.payment_service.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.restart.payment_service.export.PaymentExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Fragment d'export RGPD détenu par payment-service : l'historique de paiement.
 * Appel de service à service, non routé par la passerelle, protégé par le secret
 * interne. Chemin {@code /internal/export}, distinct de {@code /internal/payments}.
 */
@RestController
@RequestMapping("/internal/export")
@RequiredArgsConstructor
@Tag(name = "Interne", description = "Appels de service à service. Non routé par la passerelle.")
public class InternalPaymentExportController {

    private final PaymentExportService exportService;

    @GetMapping("/{subjectId}")
    @Operation(summary = "Historique de paiement de la personne (export RGPD)")
    public Mono<JsonNode> exporter(@PathVariable String subjectId) {
        return exportService.exporter(subjectId);
    }
}
