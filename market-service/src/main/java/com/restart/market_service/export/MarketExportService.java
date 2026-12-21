package com.restart.market_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restart.market_service.repository.AvisRepository;
import com.restart.market_service.repository.BoutiqueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les données personnelles détenues par market-service : la boutique
 * du vendeur (le cas échéant) et les avis déposés. Lecture seule.
 */
@Service
@RequiredArgsConstructor
public class MarketExportService {

    private final BoutiqueRepository boutiques;
    private final AvisRepository avis;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String authUserId) {
        Mono<JsonNode> boutique = boutiques.findByAuthUserId(authUserId)
                .map(b -> (JsonNode) sansNew(b))
                .defaultIfEmpty(mapper.nullNode());

        Mono<ArrayNode> avisDeposes = avis.findByAuthUserId(authUserId)
                .map(this::sansNew)
                .collect(mapper::createArrayNode, ArrayNode::add);

        return Mono.zip(boutique, avisDeposes).map(t -> {
            ObjectNode racine = mapper.createObjectNode();
            racine.set("boutique", t.getT1());
            racine.set("avis", t.getT2());
            return racine;
        });
    }

    private ObjectNode sansNew(Object entite) {
        ObjectNode n = mapper.convertValue(entite, ObjectNode.class);
        n.remove("new");
        return n;
    }
}
