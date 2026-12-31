package com.restart.order_service.paiement;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.paiement.PaiementStatutEvent;
import com.restart.commons.paiement.PaiementTopics;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.service.ICommandeService;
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
import java.util.UUID;

/**
 * Fait avancer une commande à {@code PAYEE} sur un encaissement RÉELLEMENT réussi.
 *
 * <h2>C'est l'encaissement qui décide, pas la demande de paiement</h2>
 *
 * Initier un paiement ne paie rien : l'acheteur est seulement redirigé vers le
 * fournisseur. Le passage à {@code PAYEE} n'arrive QUE lorsque payment-service a
 * constaté l'encaissement auprès du fournisseur et publié
 * {@link PaiementStatutEvent} avec le statut {@code REUSSIE}. Tout autre statut
 * terminal (échec, expiration, annulation) laisse la commande {@code A_PAYER} :
 * l'acheteur pourra réessayer.
 *
 * <h2>Idempotent par construction</h2>
 *
 * La transition passe par {@link ICommandeService#fairePasserA} — le point
 * d'entrée UNIQUE des transitions pilotées de l'extérieur, celui que la machine
 * à états désignait déjà pour l'encaissement. Son verrou optimiste rend un
 * message rejoué sans effet : une commande déjà {@code PAYEE} refuse la
 * transition {@code PAYEE → PAYEE}, et ce refus est traité comme « déjà fait »,
 * jamais comme une panne. Un même « REUSSIE » reçu deux fois ne paie pas deux fois.
 *
 * <h2>order-service ne connaît pas payment-service</h2>
 *
 * On ne consomme qu'un contrat générique de platform-commons. La valeur du
 * statut ({@code REUSSIE}) est une chaîne du contrat, dupliquée ici en
 * constante : hisser l'énumération de payment-service dans le commun créerait la
 * dépendance que l'événement existe justement pour éviter.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PaiementStatutListener {

    /**
     * Le seul statut qui fait avancer la commande. Reprend, en chaîne, la valeur
     * {@code StatutPaiement.REUSSIE.name()} de payment-service — valeur du
     * contrat, pas un import.
     */
    private static final String PAIEMENT_REUSSI = "REUSSIE";

    private final Map<String, Object> kafkaConsumerProps;
    private final ObjectMapper objectMapper;
    private final ICommandeService commandes;

    @PostConstruct
    public void startConsuming() {
        ReceiverOptions<String, String> options =
                ReceiverOptions.<String, String>create(kafkaConsumerProps)
                        .subscription(Collections.singleton(PaiementTopics.PAIEMENT_STATUT));

        KafkaReceiver.create(options)
                .receive()
                .flatMap(this::handle)
                .retryWhen(Retry.fixedDelay(3, Duration.ofSeconds(5)))
                .onErrorResume(e -> {
                    log.error("Consommateur de statut de paiement arrêté : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Écoute des statuts de paiement sur {}", PaiementTopics.PAIEMENT_STATUT);
    }

    private Mono<Void> handle(ReceiverRecord<String, String> record) {
        return Mono.fromCallable(() ->
                        objectMapper.readValue(record.value(), PaiementStatutEvent.class))
                .flatMap(this::traiter)
                // Succès, cas « déjà fait » et commande introuvable sont des
                // issues DÉFINITIVES : on acquitte, sinon le message serait
                // rejoué sans fin. Seules les pannes d'infrastructure (base
                // injoignable) remontent et laissent l'offset NON acquitté, pour
                // un nouveau traitement.
                .doOnSuccess(v -> record.receiverOffset().acknowledge());
    }

    private Mono<Void> traiter(PaiementStatutEvent event) {
        if (!PAIEMENT_REUSSI.equals(event.statut())) {
            // Échec, expiration, annulation : la commande reste A_PAYER, rien à
            // faire avancer. On le journalise et on acquitte.
            log.info("Paiement {} non réussi ({}) pour la commande {} : commande laissée A_PAYER",
                    event.paiementId(), event.statut(), event.commandeId());
            return Mono.empty();
        }

        UUID commandeId;
        try {
            commandeId = UUID.fromString(event.commandeId());
        } catch (IllegalArgumentException | NullPointerException e) {
            // Référence opaque qui n'est pas un identifiant de commande : ce
            // paiement ne concerne pas ce domaine. Rien à faire, on acquitte.
            log.warn("Statut de paiement ignoré : référence de commande illisible « {} » "
                    + "(paiement {})", event.commandeId(), event.paiementId());
            return Mono.empty();
        }

        return commandes.fairePasserA(commandeId, StatutCommande.PAYEE,
                        "payment-service", RoleDeTransition.SYSTEME, "Encaissement confirmé")
                .doOnSuccess(c -> log.info("Commande {} passée à PAYEE (paiement {})",
                        commandeId, event.paiementId()))
                .then()
                .onErrorResume(OrderException.class, e -> {
                    // Transition refusée (déjà PAYEE : message rejoué) ou commande
                    // introuvable (supprimée) : dans les deux cas il n'y a plus
                    // rien à faire. On absorbe et on acquitte — ce n'est pas une
                    // panne, et rejouer ne changerait rien.
                    log.info("Statut de paiement sans effet sur la commande {} : {} "
                            + "(paiement {})", commandeId, e.getMessage(), event.paiementId());
                    return Mono.empty();
                });
    }
}
