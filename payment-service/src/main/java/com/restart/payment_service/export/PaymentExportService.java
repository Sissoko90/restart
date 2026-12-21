package com.restart.payment_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restart.payment_service.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Rassemble l'historique de paiement de la personne.
 *
 * <h2>Export potentiellement PARTIEL, et c'est dit</h2>
 *
 * Le payeur est identifié par {@code utilisateur_id}, posé par le service
 * appelant (order-service) et <b>nullable</b> : les paiements initiés sans
 * utilisateur rattaché ne sont pas retrouvables par {@code subjectId}. L'export
 * couvre donc les paiements dont {@code utilisateur_id} est renseigné. On ne
 * croise pas avec order-service pour remonter via {@code commande_id} :
 * payment-service ne connaît pas cette correspondance.
 *
 * <p>Les jetons d'authenticité du webhook ({@code payToken}, {@code notifToken})
 * sont retirés : ce sont des secrets de vérification, pas des données de la
 * personne.
 */
@Service
@RequiredArgsConstructor
public class PaymentExportService {

    private static final List<String> A_RETIRER = List.of("payToken", "notifToken", "new");

    private final PaymentRepository paiements;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String utilisateurId) {
        return paiements.findByUtilisateurId(utilisateurId)
                .map(p -> {
                    ObjectNode n = mapper.convertValue(p, ObjectNode.class);
                    n.remove(A_RETIRER);
                    return n;
                })
                .collect(mapper::createArrayNode, ArrayNode::add)
                .map(liste -> {
                    ObjectNode racine = mapper.createObjectNode();
                    racine.set("paiements", liste);
                    return racine;
                });
    }
}
