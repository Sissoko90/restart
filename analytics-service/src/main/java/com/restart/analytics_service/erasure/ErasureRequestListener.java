package com.restart.analytics_service.erasure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.erasure.ErasureCompletedEvent;
import com.restart.commons.erasure.ErasureTopics;
import com.restart.commons.erasure.UserErasureRequestedEvent;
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
 * Traite les demandes d'effacement venues d'auth-service, cote analytics. Calque
 * geo-service.
 *
 * <p>On n'accuse qu'APRES avoir supprime, et on n'acquitte Kafka qu'en cas de
 * succes (un echec fait rejouer). L'effacement est idempotent. Un service qui ne
 * detient rien accuse quand meme avec {@code recordsErased = 0} : c'est ce qui
 * distingue « rien a effacer » de « service muet ».
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ErasureRequestListener {

    private static final String DETAILS = "evenements analytiques et faits d'achat";

    private final Map<String, Object> kafkaConsumerProps;
    private final ObjectMapper objectMapper;
    private final AnalyticsErasureService erasureService;
    private final KafkaSender<String, String> erasureKafkaSender;

    @Value("${spring.application.name:analytics-service}")
    private String serviceName;

    @PostConstruct
    public void startConsuming() {
        ReceiverOptions<String, String> options =
                ReceiverOptions.<String, String>create(kafkaConsumerProps)
                        .subscription(Collections.singleton(ErasureTopics.ERASURE_REQUESTED));

        KafkaReceiver.create(options)
                .receive()
                // concatMap : les demandes sont traitees une a une, dans l'ordre —
                // on n'acquitte jamais un offset AU-DELA d'une demande en echec.
                .concatMap(this::handle)
                .onErrorResume(e -> {
                    log.error("Consommateur d'effacement arrete sur echec persistant — "
                            + "rejeu au redemarrage (offset non acquitte) : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Ecoute des demandes d'effacement sur {}", ErasureTopics.ERASURE_REQUESTED);
    }

    private Mono<Void> handle(ReceiverRecord<String, String> record) {
        return Mono.fromCallable(() ->
                        objectMapper.readValue(record.value(), UserErasureRequestedEvent.class))
                .flatMap(event -> {
                    log.info("Effacement demande pour {} (demande {})",
                            event.subjectId(), event.requestId());

                    return erasureService.erase(event.subjectId())
                            .flatMap(erased -> accuser(event, erased))
                            .doOnSuccess(v -> record.receiverOffset().acknowledge());
                })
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
                .doOnNext(r -> log.info("Accuse d'effacement emis pour la demande {}",
                        event.requestId()))
                .then();
    }
}
