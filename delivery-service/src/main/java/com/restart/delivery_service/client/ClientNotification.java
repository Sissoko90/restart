package com.restart.delivery_service.client;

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
 * l'acheteur (code OTP de remise) sans que delivery ne connaisse ses
 * coordonnées : notification-service les résout.
 *
 * <h2>Best-effort, par discipline</h2>
 *
 * Une notification ne doit JAMAIS faire échouer ce qui l'a déclenchée (ici, le
 * passage {@code EN_LIVRAISON}). Toute erreur d'émission est avalée et journalée
 * — le livreur peut toujours faire renvoyer le code. Même choix
 * qu'order-service ({@code PublicateurDeNotificationOrder}).
 *
 * <h2>Le code voyage comme VARIABLE, le hash reste en base</h2>
 *
 * L'OTP part ici en clair dans {@code variables} (c'est son objet : l'acheteur
 * doit le lire), mais n'est stocké qu'en SHA-256 dans {@code preuve}. delivery
 * ne garde donc jamais le code en clair.
 */
@Component
public class ClientNotification {

    private static final Logger log = LoggerFactory.getLogger(ClientNotification.class);

    private final KafkaSender<String, String> notificationKafkaSender;
    private final ObjectMapper json;

    public ClientNotification(KafkaSender<String, String> notificationKafkaSender,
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
