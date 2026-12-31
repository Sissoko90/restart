package com.restart.geo_service.export;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.restart.geo_service.repository.AdresseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les données personnelles détenues par geo-service pour l'export
 * RGPD (droit d'accès, art. 15).
 *
 * <p>geo ne détient qu'une donnée nominative : le <b>carnet d'adresses</b> de la
 * personne (le reste — pays, zones, unités — est du référentiel partagé). On le
 * restitue intégralement.
 *
 * <p>Jackson 3 ({@code tools.jackson}) et non Jackson 2 : c'est l'encodeur de la
 * pile WebFlux. Un {@code JsonNode} de Jackson 2 serait silencieusement perdu à
 * la sérialisation de la réponse (corps vide, 200 trompeur).
 */
@Service
@RequiredArgsConstructor
public class GeoExportService {

    private final AdresseRepository adresses;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String subjectId) {
        return adresses.findByAuthUserIdOrderByCreatedAtDesc(subjectId)
                .map(this::sansNew)
                .collect(mapper::createArrayNode, ArrayNode::add)
                .map(carnet -> {
                    ObjectNode racine = mapper.createObjectNode();
                    racine.set("adresses", carnet);
                    return racine;
                });
    }

    /** Sérialise l'entité, en retirant l'artefact Persistable {@code new}. */
    private ObjectNode sansNew(Object entite) {
        ObjectNode n = mapper.convertValue(entite, ObjectNode.class);
        n.remove("new");
        return n;
    }
}
