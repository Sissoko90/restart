package com.restart.notification_service.listener;

import com.restart.commons.session.SessionRevokedEvent;
import com.restart.commons.session.SessionTopics;
import com.restart.notification_service.repositories.JetonDAppareilRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * Écoute les révocations de session et retire le jeton push de l'appareil quitté.
 *
 * <h2>Ce que son absence laissait passer</h2>
 *
 * À la déconnexion volontaire, le client retire lui-même son jeton push (l'appel
 * est encore authentifié). Mais une révocation SUBIE — bannissement, « ce n'était
 * pas moi », expulsion à distance — part du serveur : le client ne peut plus
 * rien retirer, sa session est coupée. Le jeton push restait alors enregistré,
 * et le compte continuait de recevoir ses notifications sur un appareil dont il
 * est sorti — sur un appareil partagé, une fuite (alerte de sécurité, montant
 * de commande).
 *
 * <h2>Le même patron que l'écouteur d'effacement</h2>
 *
 * Recevoir, agir, acquitter — et n'acquitter le décalage qu'au succès, pour
 * qu'un retrait manqué soit relu. Le retrait est idempotent (un second passage
 * ne retire rien de plus), donc une relecture ne coûte rien.
 *
 * <h2>Ciblé sur le couple (personne, appareil)</h2>
 *
 * On ne retire QUE le jeton de l'appareil révoqué, pour le compte concerné. Sans
 * {@code deviceId}, on ne touche à rien : une révocation sans appareil identifié
 * (ancien client) ne doit pas couper, au hasard, un autre appareil de la personne.
 */
@Component
public class EcouteurDeRevocationDeSession {

    private static final Logger log =
            LoggerFactory.getLogger(EcouteurDeRevocationDeSession.class);

    private final Map<String, Object> proprietesDuConsommateur;
    private final ObjectMapper jackson;
    private final JetonDAppareilRepository appareils;

    public EcouteurDeRevocationDeSession(Map<String, Object> kafkaConsumerProps,
                                         ObjectMapper jackson,
                                         JetonDAppareilRepository appareils) {
        this.proprietesDuConsommateur = kafkaConsumerProps;
        this.jackson = jackson;
        this.appareils = appareils;
    }

    @PostConstruct
    public void commencerAEcouter() {
        ReceiverOptions<String, String> options =
                ReceiverOptions.<String, String>create(proprietesDuConsommateur)
                        .subscription(Collections.singleton(SessionTopics.SESSION_REVOKED));

        KafkaReceiver.create(options)
                .receive()
                // concatMap et non flatMap : on traite les révocations une par une,
                // dans l'ordre des décalages. Un retrait lent ne laisse pas un
                // décalage ultérieur être acquitté avant lui.
                .concatMap(this::traiter)
                .retryWhen(Retry.fixedDelay(3, Duration.ofSeconds(5)))
                .onErrorResume(panne -> {
                    log.error("Consommateur de révocation de session arrêté : {}",
                            panne.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Écoute des révocations de session sur {}", SessionTopics.SESSION_REVOKED);
    }

    private Mono<Void> traiter(ReceiverRecord<String, String> enregistrement) {
        return Mono.fromCallable(() ->
                        jackson.readValue(enregistrement.value(), SessionRevokedEvent.class))
                .flatMap(this::retirerLeJetonDeLAppareil)
                .doOnSuccess(rien -> enregistrement.receiverOffset().acknowledge())
                .onErrorResume(panne -> {
                    // On arrive ici APRÈS les tentatives bornées du retrait
                    // (voir retirerLeJetonDeLAppareil) : la panne est donc durable.
                    // On NE l'acquitte pas, mais on ne bloque pas non plus le flux
                    // sur un enregistrement empoisonné — le push reste une hygiène
                    // best-effort, et le jeton finira retiré par la purge des
                    // dormants ou par un UNREGISTERED de FCM. (Un vrai filet
                    // nécessiterait une file de rebut dédiée.)
                    log.error("Retrait du jeton push abandonné pour cette révocation : {}",
                            panne.getMessage());
                    return Mono.empty();
                });
    }

    private Mono<Void> retirerLeJetonDeLAppareil(SessionRevokedEvent evenement) {
        if (evenement.deviceId() == null || evenement.deviceId().isBlank()) {
            // Rien d'identifiable : on ne coupe pas au hasard un autre appareil.
            return Mono.empty();
        }
        return appareils.retirerParAppareil(evenement.userId(), evenement.deviceId())
                // Retrait idempotent : on le retente sur une panne TRANSITOIRE
                // (coupure base) avant d'abandonner, plutôt que de perdre d'emblée
                // la demande parce qu'un décalage ultérieur acquitté commiterait
                // au-delà d'elle.
                .retryWhen(Retry.backoff(3, Duration.ofMillis(200)))
                .doOnNext(retires -> {
                    if (retires > 0) {
                        log.info("{} jeton(s) push retiré(s) pour un appareil révoqué", retires);
                    }
                })
                .then();
    }
}
