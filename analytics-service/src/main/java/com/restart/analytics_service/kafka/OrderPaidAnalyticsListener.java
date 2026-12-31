package com.restart.analytics_service.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.analytics_service.service.EnregistrementFaitAchat;
import com.restart.commons.livraison.CommandePayeeEvent;
import com.restart.commons.livraison.LivraisonTopics;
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
 * Enregistre un fait d'achat des qu'une commande est payee. Calque
 * {@code delivery-service.OrderPaidListener}.
 *
 * <h2>Declencheur : {@code order.paid} (meme topic que delivery)</h2>
 *
 * On consomme {@link LivraisonTopics#COMMANDE_PAYEE} — acquittement MANUEL,
 * idempotence sur l'identifiant de commande (inbox + unicite). analytics et
 * delivery sont deux CONSOMMATEURS du meme evenement, avec des group-id distincts
 * (chacun recoit sa copie).
 *
 * <h2>Quand acquitter</h2>
 *
 * Succes, doublon absorbe et reference illisible sont DEFINITIFS : on acquitte
 * (sinon rejeu sans fin). Seule une panne base laisse l'offset non acquitte, pour
 * un nouveau traitement.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrderPaidAnalyticsListener {

    private final Map<String, Object> kafkaConsumerProps;
    private final ObjectMapper objectMapper;
    private final EnregistrementFaitAchat enregistrement;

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
                    log.error("Consommateur order.paid (analytics) arrete : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Ecoute des commandes payees sur {} (fait d'achat)", LivraisonTopics.COMMANDE_PAYEE);
    }

    private Mono<Void> traiter(ReceiverRecord<String, String> record) {
        return Mono.fromCallable(() ->
                        objectMapper.readValue(record.value(), CommandePayeeEvent.class))
                .flatMap(enregistrement::enregistrer)
                .onErrorResume(IllegalArgumentException.class, e -> {
                    // Message illisible (JSON casse) : definitif pour CE message, on
                    // absorbe et on acquitte. Les pannes base ne passent pas ici.
                    log.warn("order.paid illisible, absorbe : {}", e.getMessage());
                    return Mono.empty();
                })
                .doOnSuccess(v -> record.receiverOffset().acknowledge());
    }
}
