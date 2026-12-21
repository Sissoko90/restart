package com.restart.notification_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restart.notification_service.repositories.JetonDAppareilRepository;
import com.restart.notification_service.repositories.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les données personnelles détenues par notification-service :
 * l'historique des notifications et les appareils enregistrés (push).
 *
 * <p>Le jeton d'appareil brut (identifiant technique secret côté fournisseur)
 * est retiré ; on conserve la plateforme et les dates. Les préférences par canal
 * ne vivent pas ici mais dans setting-service.
 */
@Service
@RequiredArgsConstructor
public class NotificationExportService {

    private final NotificationRepository notifications;
    private final JetonDAppareilRepository jetons;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String destinataireId) {
        Mono<ArrayNode> notifs = notifications.toutesPourEffacement(destinataireId)
                .map(this::sansNew)
                .collect(mapper::createArrayNode, ArrayNode::add);

        Mono<ArrayNode> appareils = jetons.parDestinataire(destinataireId)
                .map(j -> {
                    ObjectNode n = sansNew(j);
                    n.remove("jeton"); // identifiant technique secret du fournisseur push
                    return n;
                })
                .collect(mapper::createArrayNode, ArrayNode::add);

        return Mono.zip(notifs, appareils).map(t -> {
            ObjectNode racine = mapper.createObjectNode();
            racine.set("notifications", t.getT1());
            racine.set("appareils", t.getT2());
            return racine;
        });
    }

    private ObjectNode sansNew(Object entite) {
        ObjectNode n = mapper.convertValue(entite, ObjectNode.class);
        n.remove("new");
        return n;
    }
}
