package com.restart.delivery_service.erasure;

import com.restart.commons.erasure.ErasureCompletedEvent;
import com.restart.commons.erasure.ErasureTopics;
import com.restart.commons.erasure.UserErasureRequestedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverOptions;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;

/**
 * Traite les demandes d'effacement venues d'auth-service, côté delivery-service.
 *
 * <p>Même contrat que les autres services : on n'accuse qu'APRÈS avoir anonymisé,
 * et on n'acquitte Kafka qu'en cas de succès (un échec fait rejouer l'événement).
 * L'effacement est idempotent — ré-anonymiser des missions déjà anonymisées ne
 * change rien. Un service qui ne détient rien de la personne accuse quand même,
 * avec {@code recordsErased = 0} : c'est ce qui distingue « rien à effacer » de
 * « service muet » (voir {@link ErasureCompletedEvent}).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ErasureRequestListener {

    private static final String DETAILS = "missions (destination) + profil livreur";

    private final Map<String, Object> kafkaConsumerProps;
    private final ObjectMapper objectMapper;
    private final DeliveryErasureService erasureService;
    private final KafkaSender<String, String> erasureKafkaSender;

    @Value("${spring.application.name:delivery-service}")
    private String serviceName;

    @PostConstruct
    public void startConsuming() {
        ReceiverOptions<String, String> options =
                ReceiverOptions.<String, String>create(kafkaConsumerProps)
                        .subscription(Collections.singleton(ErasureTopics.ERASURE_REQUESTED));

        KafkaReceiver.create(options)
                .receive()
                // concatMap, PAS flatMap : les demandes sont traitées une à une,
                // dans l'ordre. C'est ce qui garantit qu'on n'acquitte jamais un
                // offset AU-DELÀ d'une demande en échec — avec flatMap, un
                // traitement concurrent réussi aurait acquitté un offset supérieur
                // et la demande en échec aurait été perdue (acquittée par-dessus).
                .concatMap(this::handle)
                .onErrorResume(e -> {
                    // Échec PERSISTANT (après les réessais par enregistrement) : on
                    // s'arrête au lieu de poursuivre en silence. L'offset de la
                    // demande en échec n'a pas été acquitté — elle sera rejouée au
                    // redémarrage. Perdre une demande d'effacement (fail-open) est
                    // pire qu'interrompre la consommation (fail-closed) : le premier
                    // est une violation RGPD muette, le second est visible et se
                    // répare. Faute de file d'attente de rebut (DLT), c'est le bon
                    // compromis pour une opération de conformité, à faible volume.
                    log.error("Consommateur d'effacement arrêté sur échec persistant — "
                            + "rejeu au redémarrage (offset non acquitté) : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Écoute des demandes d'effacement sur {}", ErasureTopics.ERASURE_REQUESTED);
    }

    private Mono<Void> handle(ReceiverRecord<String, String> record) {
        return Mono.fromCallable(() ->
                        objectMapper.readValue(record.value(), UserErasureRequestedEvent.class))
                .flatMap(event -> {
                    log.info("Effacement demandé pour {} (demande {})",
                            event.subjectId(), event.requestId());

                    return erasureService.erase(event.subjectId())
                            .flatMap(erased -> accuser(event, erased))
                            .doOnSuccess(v -> record.receiverOffset().acknowledge());
                })
                // Réessai BORNÉ par enregistrement avant d'abandonner. PAS de
                // onErrorResume ici : un échec après les réessais DOIT remonter
                // (vers le onErrorResume du flux, qui arrête la consommation sans
                // acquitter), jamais être absorbé en rendant Mono.empty() — ce qui
                // laisserait croire l'effacement fait et acquitterait l'offset.
                .retryWhen(Retry.backoff(3, Duration.ofSeconds(5)));
    }

    private Mono<Void> accuser(UserErasureRequestedEvent event, int erased) {
        ErasureCompletedEvent ack = ErasureCompletedEvent.of(
                event.requestId(), serviceName, erased, DETAILS);

        return Mono.fromCallable(() -> objectMapper.writeValueAsString(ack))
                .map(json -> new ProducerRecord<String, String>(
                        ErasureTopics.ERASURE_COMPLETED, event.requestId().toString(), json))
                .flatMapMany(record -> erasureKafkaSender
                        .send(Mono.just(SenderRecord.create(record, event.requestId().toString()))))
                .doOnNext(r -> log.info("Accusé d'effacement émis pour la demande {}",
                        event.requestId()))
                .then();
    }
}
