package com.abdatytch.auth_service.service.securite;

import com.abdatytch.commons.notification.DemandeDeNotification;
import com.abdatytch.commons.notification.SujetsNotification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;
import org.springframework.stereotype.Component;

/**
 * Publie une {@link DemandeDeNotification} sur Kafka — le chemin qui atteint les
 * canaux riches (IN_APP, WEBSOCKET, PUSH), là où {@code IMessagerieSortante} ne
 * sait faire que COURRIEL/SMS.
 *
 * <h2>auth-service, premier producteur de ce sujet</h2>
 *
 * Le pipeline de notification-service (consommateur, orchestrateur, cinq canaux)
 * était prêt mais sans producteur : rien n'alimentait {@code notification.demandee}.
 * Ce composant est le premier. Il réutilise le {@code KafkaSender} réactif déjà
 * configuré ({@code KafkaProducerConfig}, sérialiseur JSON) ; notification-service
 * lit la valeur comme du JSON vers {@code DemandeDeNotification}.
 *
 * <h2>Best-effort : une alerte ne fait jamais échouer l'opération</h2>
 *
 * Comme {@code IMessagerieSortante.envoyer}, une panne de Kafka ne doit pas faire
 * paraître échouée l'opération signalée (connexion, activation). L'erreur est
 * journalisée — par son type, jamais son message — puis avalée.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PublicateurDeNotification {

    /** Clef de partitionnement : le destinataire, pour l'ordre par compte. */
    private final KafkaSender<String, Object> reactiveKafkaSender;

    public Mono<Void> publier(DemandeDeNotification demande) {
        ProducerRecord<String, Object> enregistrement = new ProducerRecord<>(
                SujetsNotification.DEMANDE, demande.destinataireId(), demande);

        return reactiveKafkaSender
                .send(Mono.just(SenderRecord.create(enregistrement, demande.demandeId())))
                .doOnError(erreur -> log.error(
                        "Publication de la demande de notification échouée ({})",
                        erreur.getClass().getSimpleName()))
                // Best-effort : on n'interrompt pas l'opération déclencheuse.
                .onErrorResume(erreur -> Flux.empty())
                .then();
    }
}
