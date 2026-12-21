package com.restart.quotas_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restart.quotas_service.repositories.UserConsumptionRepository;
import com.restart.quotas_service.repositories.UserQuotaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les données de quota et de consommation de la personne.
 *
 * <p>L'identifiant du porteur est la clé primaire des deux tables Cassandra :
 * on lit par {@code findById}. Un volet nul signifie simplement qu'aucune ligne
 * n'existe pour cette personne.
 */
@Service
@RequiredArgsConstructor
public class QuotaExportService {

    private final UserQuotaRepository quotas;
    private final UserConsumptionRepository consommations;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String userId) {
        Mono<JsonNode> quota = quotas.findById(userId)
                .map(q -> (JsonNode) mapper.convertValue(q, ObjectNode.class))
                .defaultIfEmpty(mapper.nullNode());
        Mono<JsonNode> conso = consommations.findById(userId)
                .map(c -> (JsonNode) mapper.convertValue(c, ObjectNode.class))
                .defaultIfEmpty(mapper.nullNode());
        return Mono.zip(quota, conso).map(t -> {
            ObjectNode racine = mapper.createObjectNode();
            racine.set("quota", t.getT1());
            racine.set("consommation", t.getT2());
            return racine;
        });
    }
}
