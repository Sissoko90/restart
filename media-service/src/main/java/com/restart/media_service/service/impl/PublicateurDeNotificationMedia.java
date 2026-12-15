package com.restart.media_service.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.commons.notification.SujetsNotification;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;

/**
 * Publie une {@link DemandeDeNotification} sur Kafka — le chemin qui atteint les
 * canaux RICHES (IN_APP, WEBSOCKET, PUSH) jusqu'a la cloche du proprietaire.
 *
 * <p>Miroir du {@code PublicateurDeNotificationMarket} d'auth/market : media n'a
 * pas spring-kafka, on serialise nous-memes en JSON et on publie une valeur
 * {@code String}. Le consommateur ({@code DemandeDeNotificationListener}) lit la
 * valeur en {@code String} puis la relit en {@link DemandeDeNotification}.
 *
 * <p><b>Best-effort</b> : la decision sur la piece est DEJA ecrite quand on
 * arrive ici. Une panne de Kafka ne doit jamais faire paraitre la decision
 * echouee — l'erreur est journalisee par son type, puis avalee.
 *
 * <p>Aucune coordonnee ne circule : on publie un {@code destinataireId} (le
 * {@code sub} du deposant) et un MODELE ; notification-service resout l'adresse
 * et calcule le lien de navigation ({@code CalculateurDeLien}).
 *
 * <p>On injecte le bean {@code kafkaSender} ({@code <String,String>}) et non
 * {@code reactiveKafkaSender} ({@code <String,Object>}) : la valeur est deja un
 * JSON pret, d'ou le {@link Qualifier}.
 */
@Component
public class PublicateurDeNotificationMedia {

    private static final Logger log =
            LoggerFactory.getLogger(PublicateurDeNotificationMedia.class);

    private final KafkaSender<String, String> kafkaSender;
    private final ObjectMapper json;

    public PublicateurDeNotificationMedia(
            @Qualifier("kafkaSender") KafkaSender<String, String> kafkaSender,
            @Qualifier("objectMapper") ObjectMapper json) {
        this.kafkaSender = kafkaSender;
        this.json = json;
    }

    /** Destinataire special lu par notification-service : « tous les admins ». */
    private static final String DESTINATAIRE_ADMINS = "role:ADMIN";

    /**
     * Diffuse une notification a TOUS les administrateurs (in-app + e-mail).
     * notification-service detend le destinataire {@code role:ADMIN} en une
     * remise par compte admin. Best-effort, comme {@link #publier}.
     */
    public Mono<Void> diffuserAuxAdmins(String modele, java.util.Map<String, String> variables) {
        DemandeDeNotification demande = new DemandeDeNotification(
                java.util.UUID.randomUUID(), DESTINATAIRE_ADMINS,
                java.util.List.of(com.restart.commons.notification.CanalDeNotification.COURRIEL,
                        com.restart.commons.notification.CanalDeNotification.IN_APP,
                        com.restart.commons.notification.CanalDeNotification.WEBSOCKET),
                modele, variables, DemandeDeNotification.Urgence.NORMALE, "media-service",
                null, java.time.Instant.now());
        return publier(demande);
    }

    public Mono<Void> publier(DemandeDeNotification demande) {
        final String valeur;
        try {
            valeur = json.writeValueAsString(demande);
        } catch (Exception serialisation) {
            log.warn("Demande de notification non serialisable ({})",
                    serialisation.getClass().getSimpleName());
            return Mono.empty();
        }

        ProducerRecord<String, String> enregistrement = new ProducerRecord<>(
                SujetsNotification.DEMANDE, demande.destinataireId(), valeur);

        return kafkaSender
                .send(Mono.just(SenderRecord.create(enregistrement, demande.demandeId().toString())))
                .doOnError(erreur -> log.warn(
                        "Publication de la demande de notification echouee ({})",
                        erreur.getClass().getSimpleName()))
                // Best-effort : on n'interrompt pas la decision deja ecrite.
                .onErrorResume(erreur -> Flux.empty())
                .then();
    }
}
