package com.restart.delivery_service.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.livraison.CommandePayeeEvent;
import com.restart.commons.livraison.LivraisonTopics;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.service.CreationLivraisonService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverOptions;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;

/**
 * Crée une livraison dès qu'une commande est payée.
 *
 * <h2>Déclencheur : {@code order.paid} (outbox order → inbox delivery)</h2>
 *
 * order publie l'événement via son outbox, dans la même transaction que le
 * passage {@code PAYEE}. Ici on le consomme — acquittement MANUEL, et idempotence
 * sur l'identifiant de commande (inbox + unicité {@code commande_id}). Même
 * schéma que {@code order-service.PaiementStatutListener}.
 *
 * <h2>Quand acquitter</h2>
 *
 * Succès, doublon absorbé et référence illisible sont des issues DÉFINITIVES : on
 * acquitte, sinon le message serait rejoué sans fin. Seule une panne base laisse
 * l'offset non acquitté, pour un nouveau traitement.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrderPaidListener {

    private final Map<String, Object> kafkaConsumerProps;
    private final ObjectMapper objectMapper;
    private final CreationLivraisonService creation;

    @PostConstruct
    public void demarrer() {
        ReceiverOptions<String, String> options =
                ReceiverOptions.<String, String>create(kafkaConsumerProps)
                        .subscription(Collections.singleton(LivraisonTopics.COMMANDE_PAYEE));

        KafkaReceiver.create(options)
                .receive()
                .flatMap(this::traiter)
                .retryWhen(Retry.fixedDelay(3, Duration.ofSeconds(5)))
                .onErrorResume(e -> {
                    log.error("Consommateur order.paid arrêté : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Écoute des commandes payées sur {}", LivraisonTopics.COMMANDE_PAYEE);
    }

    private Mono<Void> traiter(ReceiverRecord<String, String> record) {
        return Mono.fromCallable(() ->
                        objectMapper.readValue(record.value(), CommandePayeeEvent.class))
                .flatMap(creation::creerDepuisPaiement)
                .onErrorResume(DeliveryException.class, e -> {
                    // Refus métier (ex. état inattendu) : définitif pour CE message,
                    // on absorbe et on acquitte. Les pannes base ne passent pas ici.
                    log.info("order.paid sans effet : {}", e.getMessage());
                    return Mono.empty();
                })
                .doOnSuccess(v -> record.receiverOffset().acknowledge());
    }
}
