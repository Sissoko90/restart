package com.restart.analytics_service.export;

import com.restart.analytics_service.repository.EvenementAnalytiqueRepository;
import com.restart.analytics_service.repository.FaitAchatRepository;
import com.restart.analytics_service.service.PseudonymisationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Rassemble les donnees d'une personne detenues par analytics-service pour
 * l'export RGPD (droit d'acces, art. 15).
 *
 * <h2>Jackson 3 ({@code tools.jackson}) et non Jackson 2</h2>
 *
 * C'est l'encodeur de la pile WebFlux. Un {@code JsonNode} de Jackson 2 serait
 * silencieusement perdu a la serialisation de la reponse (corps vide, 200
 * trompeur) — meme piege que {@code GeoExportService}.
 *
 * <h2>Le pseudonyme est recalcule depuis le subjectId</h2>
 *
 * Comme a l'effacement : on retrouve les lignes par le MEME pseudonyme stable,
 * sans jamais avoir stocke l'identifiant en clair.
 */
@Service
@RequiredArgsConstructor
public class AnalyticsExportService {

    private final EvenementAnalytiqueRepository evenements;
    private final FaitAchatRepository faits;
    private final PseudonymisationService pseudo;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String subjectId) {
        String sujet = pseudo.pseudonymiser(subjectId);
        ObjectNode racine = mapper.createObjectNode();
        if (sujet == null) {
            racine.set("evenements", mapper.createArrayNode());
            racine.set("faitsAchat", mapper.createArrayNode());
            return Mono.just(racine);
        }

        Mono<ArrayNode> evts = evenements.findBySujetPseudonymeOrderByOccurredAtDesc(sujet)
                .map(e -> (JsonNode) mapper.convertValue(e, ObjectNode.class))
                .collect(mapper::createArrayNode, ArrayNode::add);

        Mono<ArrayNode> achats = faits.findBySujetPseudonymeOrderByOccurredAtDesc(sujet)
                .map(f -> (JsonNode) mapper.convertValue(f, ObjectNode.class))
                .collect(mapper::createArrayNode, ArrayNode::add);

        return Mono.zip(evts, achats)
                .map(t -> {
                    racine.set("evenements", t.getT1());
                    racine.set("faitsAchat", t.getT2());
                    return racine;
                });
    }
}
