package com.restart.auth_service.erasure;

import com.restart.auth_service.entities.ErasureAcknowledgement;
import com.restart.auth_service.repository.ErasureAcknowledgementRepository;
import com.restart.auth_service.repository.ErasureRequestRepository;
import com.restart.commons.erasure.ErasureCompletedEvent;
import com.restart.commons.erasure.ErasureTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverOptions;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;

/**

 * Recueille les accusés d'effacement des services aval.
 *
 * <p>C'est ce qui transforme une intention en preuve. Sans ce registre,
 * auth-service saurait avoir <i>demandé</i> l'effacement, sans savoir si
 * media-service a réellement supprimé les pièces d'identité. L'article 5.2 exige
 * de pouvoir démontrer la conformité, pas seulement de l'avoir voulue.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ErasureAcknowledgementListener {

    private final Map<String, Object> kafkaConsumerProps;
    private final ObjectMapper objectMapper;
    private final ErasureAcknowledgementRepository acknowledgementRepository;
    private final ErasureRequestRepository requestRepository;

    /**

     * Services attendus pour considérer une demande comme terminée. La liste est
     * configurable : ajouter un service qui détient des données personnelles sans
     * l'inscrire ici marquerait les demandes comme terminées à tort.
     */
    @Value("${erasure.expected-services:user-service,media-service}")
    private String expectedServices;

    @PostConstruct
    public void startConsuming() {
        ReceiverOptions<String, String> options =
                ReceiverOptions.<String, String>create(kafkaConsumerProps)
                        .subscription(Collections.singleton(ErasureTopics.ERASURE_COMPLETED));

        KafkaReceiver.create(options)
                .receive()
                .flatMap(this::handle)
                .retryWhen(Retry.fixedDelay(3, Duration.ofSeconds(5)))
                .onErrorResume(e -> {
                    log.error("Consommateur d'accusés d'effacement arrêté : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Écoute des accusés d'effacement sur {}", ErasureTopics.ERASURE_COMPLETED);
    }

    private Mono<Void> handle(ReceiverRecord<String, String> record) {
        return Mono.fromCallable(() ->
                        objectMapper.readValue(record.value(), ErasureCompletedEvent.class))
                .flatMap(this::enregistrer)
                .doOnSuccess(v -> record.receiverOffset().acknowledge())
                .onErrorResume(e -> {
                    // Sans acquittement, l'événement sera relivré : c'est voulu.
                    // Perdre un accusé fausserait le registre dans le sens le plus
                    // dangereux — une demande paraîtrait inachevée alors qu'elle
                    // l'est, ou l'inverse.
                    log.error("Accusé d'effacement non enregistré : {}", e.getMessage());
                    return Mono.empty();
                });
    }

    private Mono<Void> enregistrer(ErasureCompletedEvent event) {
        String requestId = event.requestId().toString();

        return acknowledgementRepository
                .existsByRequestIdAndServiceName(requestId, event.service())
                .flatMap(dejaVu -> {
                    if (Boolean.TRUE.equals(dejaVu)) {
                        // Kafka garantit « au moins une fois » : un doublon est
                        // normal, pas une anomalie.
                        log.debug("Accusé déjà enregistré : {} / {}", requestId, event.service());
                        return Mono.empty();
                    }

                    ErasureAcknowledgement ack = new ErasureAcknowledgement();
                    ack.setId(UUID.randomUUID().toString());
                    ack.setRequestId(requestId);
                    ack.setServiceName(event.service());
                    ack.setCompletedAt(LocalDateTime.ofInstant(
                            event.completedAt(), ZoneId.systemDefault()));
                    ack.setRecordsErased(event.recordsErased());
                    ack.setDetails(event.details());

                    log.info("{} a effacé {} enregistrement(s) pour la demande {}",
                            event.service(), event.recordsErased(), requestId);

                    return acknowledgementRepository.save(ack)
                            .then(marquerTermineSiComplet(requestId));
                });
    }

    /**
     * Clôt la demande lorsque <b>chaque</b> service attendu a accusé.
     *
     * <h3>Comparaison d'ENSEMBLES, et non de comptes</h3>
     *
     * La version précédente comparait le NOMBRE d'accusés reçus à la TAILLE de la
     * liste attendue. N'importe quel service accusant remplissait alors un rang —
     * y compris un service <b>absent</b> de la liste. Il suffisait donc qu'un
     * service non recensé (par exemple notification-service, qui accuse mais
     * n'était pas inscrit) réponde à la place d'un service attendu encore en
     * retard pour que le compte soit atteint : la demande passait « terminée »
     * alors qu'un service n'avait pas encore effacé. Une demande d'effacement
     * close à tort est la pire issue — elle affirme une conformité qui n'existe
     * pas.
     *
     * <p>On compare donc l'ENSEMBLE des noms ayant accusé à l'ensemble attendu :
     * la clôture n'advient que si tous les noms attendus sont présents. Un accusé
     * d'un service hors liste n'avance plus la clôture d'un pouce, et un service
     * attendu manquant la maintient ouverte.
     */
    private Mono<Void> marquerTermineSiComplet(String requestId) {
        java.util.Set<String> attendus = ensembleAttendu();
        if (attendus.isEmpty()) {
            // Liste vide = misconfiguration. On NE clôt PAS : fermer sans aucun
            // service attendu marquerait « terminé » dès le premier accusé, dans
            // le sens dangereux. Mieux vaut une demande qui reste ouverte et se
            // voit qu'une demande close à tort.
            log.warn("erasure.expected-services est vide : la demande {} ne sera pas "
                    + "clôturée automatiquement", requestId);
            return Mono.empty();
        }

        return acknowledgementRepository.findByRequestId(requestId)
                .map(ErasureAcknowledgement::getServiceName)
                .collect(java.util.stream.Collectors.toSet())
                .filter(acquittes -> acquittes.containsAll(attendus))
                .flatMap(acquittes -> requestRepository.findById(requestId))
                .flatMap(request -> {
                    request.setCompletedAt(LocalDateTime.now());
                    log.info("Demande d'effacement {} terminée — tous les services attendus "
                            + "ont accusé", requestId);
                    return requestRepository.save(request);
                })
                .then();
    }

    /** Ensemble des noms de services attendus (vides et espaces ignorés). */
    private java.util.Set<String> ensembleAttendu() {
        java.util.Set<String> noms = new java.util.LinkedHashSet<>();
        if (expectedServices == null || expectedServices.isBlank()) {
            return noms;
        }
        for (String nom : expectedServices.split(",")) {
            String propre = nom.trim();
            if (!propre.isEmpty()) {
                noms.add(propre);
            }
        }
        return noms;
    }
}
