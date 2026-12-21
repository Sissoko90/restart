package com.restart.media_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restart.media_service.repository.MediaFileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Rassemble les MÉTADONNÉES des documents de la personne — jamais les binaires,
 * jamais les chemins de stockage.
 *
 * <p>L'export restitue ce que la personne reconnaît (type, nom d'origine,
 * statut, dates), et retire tout ce qui est interne ou sensible : chemin de
 * stockage, seau, empreinte, métadonnées techniques, drapeaux de sécurité, IP et
 * agent d'envoi. Donner un chemin de stockage n'apprendrait rien d'utile à la
 * personne et exposerait l'organisation du stockage.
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
