package com.restart.order_service.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.commons.notification.SujetsNotification;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;

/**
 * Publie une {@link DemandeDeNotification} sur Kafka — le chemin qui atteint
 * l'acheteur (IN_APP, WEBSOCKET, PUSH, courriel) sans qu'order-service ne
 * connaisse ses coordonnées : notification-service les résout.
 *
 * <p>Best-effort : une notification ne doit JAMAIS faire échouer la transition
 * de commande déjà écrite. Toute erreur d'émission est avalée.
 */
@Component
public class PublicateurDeNotificationOrder {

    private static final Logger log =
            LoggerFactory.getLogger(PublicateurDeNotificationOrder.class);

    private final KafkaSender<String, String> notificationKafkaSender;
    private final ObjectMapper json;

    public PublicateurDeNotificationOrder(KafkaSender<String, String> notificationKafkaSender,
                                          ObjectMapper json) {
        this.notificationKafkaSender = notificationKafkaSender;
        this.json = json;
    }

    public Mono<Void> publier(DemandeDeNotification demande) {
        final String valeur;
        try {
            valeur = json.writeValueAsString(demande);
        } catch (Exception serialisation) {
            log.warn("Demande de notification non sérialisable ({})",
                    serialisation.getClass().getSimpleName());
            return Mono.empty();
        }

        ProducerRecord<String, String> enregistrement = new ProducerRecord<>(
                SujetsNotification.DEMANDE, demande.destinataireId(), valeur);

        return notificationKafkaSender
                .send(Mono.just(SenderRecord.create(enregistrement, demande.demandeId().toString())))
                .doOnError(erreur -> log.warn(
                        "Publication de la demande de notification échouée ({})",
                        erreur.getClass().getSimpleName()))
                .onErrorResume(erreur -> Flux.empty())
                .then();
    }
}
