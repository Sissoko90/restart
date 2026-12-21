package com.restart.media_service.export;

import com.restart.media_service.repository.MediaFileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * Rassemble les MÉTADONNÉES des documents de la personne — jamais les binaires,
 * jamais les chemins de stockage.
 *
 * <p>L'export restitue ce que la personne reconnaît (type, nom d'origine,
 * statut, dates), et retire tout ce qui est interne ou sensible : chemin de
 * stockage, seau, empreinte, métadonnées techniques, drapeaux de sécurité, IP et
 * agent d'envoi.
 *
 * <p>Jackson 3 ({@code tools.jackson}) : c'est la version qu'utilise l'encodeur
 * WebFlux de Spring Boot 4. Renvoyer un nœud Jackson 2 le ferait sérialiser comme
 * un bean (dump de booléens {@code isArray/isObject/...}) au lieu de son contenu.
 * Le type {@code tools.jackson.databind.ObjectMapper} est unique ici — les deux
 * {@code com.fasterxml} (objectMapper, erasureObjectMapper) ne le concurrencent
 * pas, donc aucune ambiguïté d'injection.
 */
@Service
@RequiredArgsConstructor
public class MediaExportService {

    /** Champs internes/sensibles retirés de chaque document exporté. */
    private static final List<String> A_RETIRER = List.of(
            "storagePath", "bucketName", "thumbnailPath", "fileHash",
            "metadata", "sanitizedMetadata", "securityFlags",
            "uploadedFromIp", "userAgent", "new");

    private final MediaFileRepository documents;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String userId) {
        return documents.findByUserIdOrderByCreatedAtDesc(userId)
                .map(fichier -> {
                    ObjectNode n = mapper.convertValue(fichier, ObjectNode.class);
                    n.remove(A_RETIRER);
                    return n;
                })
                .collect(mapper::createArrayNode, ArrayNode::add)
                .map(liste -> {
                    ObjectNode racine = mapper.createObjectNode();
                    racine.set("documents", liste);
                    return racine;
                });
    }
}
