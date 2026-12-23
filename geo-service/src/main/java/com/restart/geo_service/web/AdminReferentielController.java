package com.restart.geo_service.web;

import com.restart.geo_service.dto.request.ImportReferentielRequest;
import com.restart.geo_service.service.ReferentielService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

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

    /**
     * Plafond du corps d'import, posé ICI et non globalement.
     *
     * <p>Le FeatureCollection des communes d'un pays pèse ~1,5 Mo, bien au-dessus
     * du défaut global ({@code spring.codec.max-in-memory-size} = 256 Ko) — qu'on
     * garde bas partout ailleurs. Relever le défaut global ouvrirait TOUS les
     * endpoints de geo (dont le carnet d'adresses, accessible à tout utilisateur
     * authentifié) à des corps géants. On lit donc le corps de ce seul endpoint
     * admin avec un plafond explicite.
     */
    private static final int MAX_CORPS_OCTETS = 20 * 1024 * 1024;

    private final ReferentielService referentielService;
    private final ObjectMapper mapper;

    @PostMapping(value = "/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Importer un niveau d'unités administratives (FeatureCollection GeoJSON)")
    public Mono<Map<String, Integer>> importer(@RequestBody Flux<DataBuffer> corps) {
        return DataBufferUtils.join(corps, MAX_CORPS_OCTETS)
                .map(buffer -> {
                    byte[] octets = new byte[buffer.readableByteCount()];
                    buffer.read(octets);
                    DataBufferUtils.release(buffer);
                    return octets;
                })
                // La requête est validée EN PROFONDEUR par le service (pays ouvert,
                // position ≥ 1, FeatureCollection non vide) : pas de @Valid ici.
                .map(octets -> mapper.readValue(octets, ImportReferentielRequest.class))
                .flatMap(referentielService::importer)
                .map(n -> Map.of("importes", n));
    }
}
