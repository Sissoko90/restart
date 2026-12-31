package com.restart.payment_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.paiement.PaiementStatutEvent;
import com.restart.commons.paiement.PaiementTopics;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;

/**
 * Publie le statut terminal d'un paiement sur la file générique.
 *
 * <h2>Agnostique au domaine, par construction</h2>
 *
 * Ce composant ne connaît ni commande ni projet : il reçoit une référence
 * opaque et un statut, et les émet. Le contrat vit dans platform-commons
 * ({@link PaiementStatutEvent}), payment-service n'importe aucun service métier.
 *
 * <h2>La clé de partition est la référence de commande</h2>
 *
 * Tous les statuts d'un même paiement portent la même clé : Kafka garantit
 * alors leur ordre relatif pour un consommateur donné. Comme un paiement
 * n'atteint qu'UN statut terminal (payment-service ne retouche jamais un statut
 * terminal), il n'y a de toute façon qu'un message terminal par paiement.
 */
@Component
public class PublicateurDeStatutPaiement {

    private static final Logger log = LoggerFactory.getLogger(PublicateurDeStatutPaiement.class);

    private final KafkaSender<String, String> paiementKafkaSender;
    private final ObjectMapper objectMapper;

    public PublicateurDeStatutPaiement(KafkaSender<String, String> paiementKafkaSender,
                                       ObjectMapper objectMapper) {
        this.paiementKafkaSender = paiementKafkaSender;
        this.objectMapper = objectMapper;
    }

    /**
     * Émet un statut terminal.
     *
     * <h3>Best-effort, jamais bloquant pour l'appelant</h3>
     *
     * Le statut du paiement est DÉJÀ enregistré en base quand on arrive ici :
     * l'événement est une notification, pas la source de vérité. Un échec
     * d'émission est donc journalisé puis absorbé — propager l'erreur ferait
     * croire que l'application du statut a échoué, alors qu'elle a réussi. Le
     * producteur réessaie déjà au niveau Kafka ({@code retries}, {@code acks=all}).
     */
    public Mono<Void> publier(PaiementStatutEvent evenement) {
        return Mono.fromCallable(() -> objectMapper.writeValueAsString(evenement))
                .map(json -> new ProducerRecord<String, String>(
                        PaiementTopics.PAIEMENT_STATUT, evenement.commandeId(), json))
                .flatMapMany(record -> paiementKafkaSender
                        .send(Mono.just(SenderRecord.create(record, evenement.paiementId()))))
                .doOnNext(r -> log.info("Statut de paiement émis : paiement {} commande {} statut {}",
                        evenement.paiementId(), evenement.commandeId(), evenement.statut()))
                .then()
                .onErrorResume(e -> {
                    log.error("Statut de paiement NON émis pour le paiement {} (commande {}) : {}. "
                                    + "Le statut reste enregistré en base ; le consommateur ne sera "
                                    + "pas prévenu par cet événement.",
                            evenement.paiementId(), evenement.commandeId(), e.toString());
                    return Mono.empty();
                });
    }
}
