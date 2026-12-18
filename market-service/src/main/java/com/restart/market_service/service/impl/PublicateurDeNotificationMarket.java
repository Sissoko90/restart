package com.restart.market_service.service.impl;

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
 * Publie une {@link DemandeDeNotification} sur Kafka — le chemin qui atteint les
 * canaux RICHES (IN_APP, WEBSOCKET, PUSH), là où {@code IMessagerieSortante} ne
 * sait faire que COURRIEL/SMS.
 *
 * <p>Miroir du {@code PublicateurDeNotification} d'auth-service, à une
 * différence près : market n'a pas spring-kafka, donc on sérialise nous-mêmes en
 * JSON et on publie une valeur {@code String}. Le consommateur
 * ({@code DemandeDeNotificationListener}) lit justement la valeur en
 * {@code String} puis la relit en {@link DemandeDeNotification} — compatible.
 *
 * <p><b>Best-effort</b> : une décision de modération est déjà écrite en base
 * quand on arrive ici. Une panne de Kafka ne doit donc jamais faire paraître la
 * décision échouée — l'erreur est journalisée par son type, puis avalée.
 *
 * <p>Aucune coordonnée ne circule : on publie un {@code destinataireId} (le
 * {@code sub} du vendeur) et un MODÈLE ; notification-service résout l'adresse et
 * calcule le lien de navigation ({@code CalculateurDeLien}).
 */
@Component
public class PublicateurDeNotificationMarket {

    private static final Logger log =
            LoggerFactory.getLogger(PublicateurDeNotificationMarket.class);

    private final KafkaSender<String, String> notificationKafkaSender;
    private final ObjectMapper json;

    public PublicateurDeNotificationMarket(KafkaSender<String, String> notificationKafkaSender,
                                           ObjectMapper json) {
        this.notificationKafkaSender = notificationKafkaSender;
        this.json = json;
    }

    /** Destinataire spécial lu par notification-service : « tous les admins ». */
    private static final String DESTINATAIRE_ADMINS = "role:ADMIN";

    /**
     * Diffuse une notification à TOUS les administrateurs (in-app + e-mail).
     * notification-service détend le destinataire {@code role:ADMIN} en une
     * remise par compte admin. Best-effort, comme {@link #publier}.
     */
    public Mono<Void> diffuserAuxAdmins(String modele, java.util.Map<String, String> variables) {
        DemandeDeNotification demande = new DemandeDeNotification(
                java.util.UUID.randomUUID(), DESTINATAIRE_ADMINS,
                java.util.List.of(com.restart.commons.notification.CanalDeNotification.COURRIEL,
                        com.restart.commons.notification.CanalDeNotification.IN_APP,
                        com.restart.commons.notification.CanalDeNotification.WEBSOCKET),
                modele, variables, DemandeDeNotification.Urgence.NORMALE, "market-service",
                null, java.time.Instant.now());
        return publier(demande);
    }

    public Mono<Void> publier(DemandeDeNotification demande) {
        final String valeur;
        try {
            valeur = json.writeValueAsString(demande);
        } catch (Exception serialisation) {
            // Illisible à l'émission : rien à publier. On ne fait pas échouer la
            // décision pour un défaut de sérialisation d'une notification.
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
                // Best-effort : on n'interrompt pas la décision déjà écrite.
                .onErrorResume(erreur -> Flux.empty())
                .then();
    }
}
