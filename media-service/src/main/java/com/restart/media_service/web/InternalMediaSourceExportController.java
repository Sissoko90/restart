package com.restart.media_service.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.restart.media_service.export.MediaExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Fragment d'export RGPD détenu par media-service : les MÉTADONNÉES des documents
 * de la personne.
 *
 * <p>Chemin {@code /internal/export} (source de l'export), à ne pas confondre
 * avec {@code /internal/media/export} de {@link InternalMediaExportController},
 * qui STOCKE l'archive assemblée. Les deux coexistent sans collision.
 */
@RestController
@RequestMapping("/internal/export")
@RequiredArgsConstructor
@Tag(name = "Interne", description = "Appels de service à service. Non routé par la passerelle.")
public class InternalMediaSourceExportController {

    private final MediaExportService exportService;

    @GetMapping("/{subjectId}")
    @Operation(summary = "Métadonnées des documents de la personne (export RGPD)")
    public Mono<JsonNode> exporter(@PathVariable String subjectId) {
        return exportService.exporter(subjectId);
    }
}
