package com.restart.delivery_service.scheduler;

import com.restart.delivery_service.entities.OutboxMessage;
import com.restart.delivery_service.repository.OutboxRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;

import java.util.UUID;

/**
 * Le relais de l'OUTBOX : publie sur Kafka les événements écrits dans la table
 * {@code outbox}, puis les marque envoyés.
 *
 * <h2>Pourquoi ce relais</h2>
 *
 * Le changement d'état d'une livraison écrit l'événement dans {@code outbox}, dans
 * la MÊME transaction (voir {@code PreuveService.publierStatutCommande}). La
 * publication Kafka, elle, ne peut pas participer à cette transaction : si on
 * l'appelait en ligne, un commit base réussi pourrait coexister avec une émission
 * perdue (ou l'inverse). Ce relais découple les deux : il lit les lignes non
 * encore envoyées et les publie après coup. Au pire un événement part deux fois —
 * les consommateurs sont idempotents (order absorbe un rejeu via le verrou
 * optimiste de la transition).
 *
 * <h2>Quand marquer envoyé</h2>
 *
 * On ne marque {@code envoye=TRUE} qu'après un accusé du broker (acks=all côté
 * producteur). Un échec d'émission n'avance pas la ligne : on incrémente seulement
 * le compteur de tentatives et on la reverra au prochain passage. La clé de
 * partition est l'identifiant de commande : les statuts d'une même commande
 * restent ordonnés (EXPEDIEE avant LIVREE).
 *
 * <p>{@code concatMap} : les lignes partent en série, pour borner la charge et
 * conserver l'ordre d'écriture. {@code fixedDelayString} : le délai court après la
 * fin du passage, pour qu'un passage lent n'en déclenche pas un autre en parallèle.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final KafkaSender<String, String> outboxKafkaSender;
    private final int lot;

    public OutboxRelay(OutboxRepository outbox,
                       KafkaSender<String, String> outboxKafkaSender,
                       @Value("${delivery.outbox.lot:50}") int lot) {
        this.outbox = outbox;
        this.outboxKafkaSender = outboxKafkaSender;
        this.lot = lot;
    }

    @Scheduled(fixedDelayString = "${delivery.outbox.relais-ms:5000}",
            initialDelayString = "${delivery.outbox.relais-ms:5000}")
    public void relancer() {
        outbox.aEnvoyer(lot)
                // concatMap : en série, pour borner la charge et garder l'ordre.
                .concatMap(this::publier)
                .subscribe(
                        ok -> { },
                        erreur -> log.error("Relais outbox interrompu", erreur));
    }

    private Mono<Void> publier(OutboxMessage message) {
        ProducerRecord<String, String> enregistrement =
                new ProducerRecord<>(message.getTopic(), message.getCle(), message.getPayload());
        SenderRecord<String, String, UUID> envoi =
                SenderRecord.create(enregistrement, message.getId());

        return outboxKafkaSender.send(Mono.just(envoi))
                .next()
                .flatMap(resultat -> {
                    if (resultat.exception() != null) {
                        log.warn("Publication outbox {} échouée : {}",
                                message.getId(), resultat.exception().getClass().getSimpleName());
                        return outbox.incrementerTentatives(message.getId()).then();
                    }
                    return outbox.marquerEnvoye(message.getId()).then();
                })
                .onErrorResume(erreur -> {
                    // Panne d'émission : on ne marque PAS envoyé, la ligne repassera.
                    log.warn("Relais outbox {} : {}",
                            message.getId(), erreur.getClass().getSimpleName());
                    return outbox.incrementerTentatives(message.getId()).then();
                });
    }
}
