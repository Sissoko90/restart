package com.restart.order_service.livraison;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.livraison.LivraisonStatutEvent;
import com.restart.commons.livraison.LivraisonTopics;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.service.ICommandeService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverOptions;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Fait avancer une commande au rythme de SA LIVRAISON.
 *
 * <h2>Déclencheur : {@code livraison.statut} (outbox delivery → order)</h2>
 *
 * delivery-service publie, via son outbox, le statut atteint par la mission :
 * {@code EN_LIVRAISON} (le colis part) puis {@code LIVREE} (remise prouvée par
 * OTP). On traduit ici ce statut de LIVRAISON en statut de COMMANDE. C'est ce qui
 * ouvre enfin, pour l'acheteur, la fenêtre de retour : elle ne s'arme qu'au
 * passage {@code LIVREE}. order n'importe jamais delivery — il ne consomme qu'un
 * contrat porté par platform-commons ({@link LivraisonStatutEvent}).
 *
 * <h2>La commande ne saute pas d'étape : on MARCHE le parcours</h2>
 *
 * Le cycle de vie interdit les sauts ({@code PAYEE → PREPAREE → EXPEDIEE →
 * LIVREE}). Or rien, en amont, ne préparait ni n'expédiait la commande : une
 * commande payée dont la livraison part est encore {@code PAYEE}. On avance donc
 * pas à pas jusqu'à la cible, en ne franchissant QUE des étapes vers l'avant :
 * <ul>
 *   <li>{@code EN_LIVRAISON} → cible {@code EXPEDIEE} (via {@code PREPAREE}) ;</li>
 *   <li>{@code LIVREE} → cible {@code LIVREE} (via {@code PREPAREE}, {@code EXPEDIEE}).</li>
 * </ul>
 *
 * <h2>Pourquoi on LIT le statut courant d'abord</h2>
 *
 * L'outbox garantit « au moins une fois » : l'événement {@code LIVREE} peut être
 * rejoué. Et {@code RETOUR_EN_COURS → LIVREE} est une transition AUTORISÉE (elle
 * sert à Sankadi pour refuser un retour). Réappliquer aveuglément {@code LIVREE}
 * sur une commande déjà livrée pour laquelle l'acheteur a ouvert un retour
 * écraserait ce retour. On lit donc le statut courant et on ne descend JAMAIS en
 * arrière : une commande déjà au stade visé (ou au-delà), ou sortie du parcours
 * logistique (annulée, retour en cours, remboursée, clôturée), est laissée telle
 * quelle. Chaque étape passe en plus par {@link ICommandeService#fairePasserA},
 * dont le verrou optimiste absorbe un rejeu concurrent.
 *
 * <h2>Quand acquitter</h2>
 *
 * Succès, rejeu sans effet et commande introuvable sont DÉFINITIFS : on acquitte,
 * sinon le message serait rejoué sans fin. Seule une panne base laisse l'offset
 * non acquitté. Même schéma que {@link com.restart.order_service.paiement.PaiementStatutListener}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LivraisonStatutListener {

    private static final String EMETTEUR = "delivery-service";

    /**
     * Le parcours logistique, dans l'ordre, À PARTIR de {@code PAYEE}. L'index sert
     * de rang : on ne franchit que des étapes de rang STRICTEMENT supérieur au rang
     * courant, donc jamais {@code PAYEE} elle-même (rang 0).
     *
     * <p>{@code A_PAYER} en est volontairement ABSENT : une commande non payée a un
     * rang -1 (hors parcours) et l'événement est ignoré. Ce listener ne doit JAMAIS
     * faire passer une commande à {@code PAYEE} — seul payment-service encaisse ;
     * sans cette exclusion, un événement de livraison sur une commande {@code A_PAYER}
     * la marcherait jusqu'à {@code LIVREE} en passant par {@code PAYEE}, soit un
     * encaissement fabriqué. Les états hors chemin (annulée, retour, remboursée,
     * clôturée) en sont également absents : une commande qui s'y trouve a quitté le
     * parcours et n'avance plus par la livraison.
     */
    private static final List<StatutCommande> PARCOURS = List.of(
            StatutCommande.PAYEE,
            StatutCommande.PREPAREE,
            StatutCommande.EXPEDIEE,
            StatutCommande.LIVREE);

    private final Map<String, Object> kafkaConsumerProps;
    private final ObjectMapper objectMapper;
    private final ICommandeService commandes;
    private final CommandeRepository commandeRepository;

    @PostConstruct
    public void startConsuming() {
        ReceiverOptions<String, String> options =
                ReceiverOptions.<String, String>create(kafkaConsumerProps)
                        .subscription(Collections.singleton(LivraisonTopics.LIVRAISON_STATUT));

        KafkaReceiver.create(options)
                .receive()
                .flatMap(this::handle)
                // transientErrors(true) : le compteur se remet à zéro après chaque
                // message traité. Le consommateur survit donc à des pannes isolées
                // tout au long de sa vie, au lieu de s'arrêter au 3e incident cumulé.
                .retryWhen(Retry.fixedDelay(3, Duration.ofSeconds(5)).transientErrors(true))
                .onErrorResume(e -> {
                    log.error("Consommateur de statut de livraison arrêté : {}", e.getMessage());
                    return Mono.empty();
                })
                .subscribe();

        log.info("Écoute des statuts de livraison sur {}", LivraisonTopics.LIVRAISON_STATUT);
    }

    private Mono<Void> handle(ReceiverRecord<String, String> record) {
        LivraisonStatutEvent event;
        try {
            event = objectMapper.readValue(record.value(), LivraisonStatutEvent.class);
        } catch (Exception illisible) {
            // Message illisible (JSON malformé, schéma inattendu) : l'erreur est
            // DÉFINITIVE pour ce message. On l'acquitte et on continue, sinon un
            // seul « poison message » bloquerait tout le consommateur à le rejouer.
            log.warn("Statut de livraison illisible, message ignoré : {}",
                    illisible.getClass().getSimpleName());
            record.receiverOffset().acknowledge();
            return Mono.empty();
        }
        // Les erreurs qui remontent de traiter() sont des pannes d'infrastructure
        // (base injoignable) : on n'acquitte PAS, l'offset sera rejoué.
        return traiter(event)
                .doOnSuccess(v -> record.receiverOffset().acknowledge());
    }

    // Package-privé (et non private) pour être exercé directement par le test
    // unitaire, sans brancher un vrai KafkaReceiver.
    Mono<Void> traiter(LivraisonStatutEvent event) {
        StatutCommande cible = cible(event.statut());
        if (cible == null) {
            // Statut de livraison qu'on ne traduit pas en statut de commande.
            log.info("Statut de livraison « {} » non traduit : ignoré (commande {})",
                    event.statut(), event.commandeId());
            return Mono.empty();
        }

        UUID commandeId;
        try {
            commandeId = UUID.fromString(event.commandeId());
        } catch (IllegalArgumentException | NullPointerException e) {
            log.warn("Statut de livraison ignoré : commande illisible « {} » (livraison {})",
                    event.commandeId(), event.livraisonId());
            return Mono.empty();
        }

        return commandeRepository.findById(commandeId)
                .flatMap(commande -> avancer(commandeId, commande.getStatut(), cible, event))
                .switchIfEmpty(Mono.fromRunnable(() -> log.info(
                        "Statut de livraison sans effet : commande {} introuvable (livraison {})",
                        commandeId, event.livraisonId())));
    }

    /** {@code EN_LIVRAISON → EXPEDIEE}, {@code LIVREE → LIVREE} ; tout autre statut n'est pas traduit. */
    private StatutCommande cible(String statut) {
        if (LivraisonStatutEvent.EN_LIVRAISON.equals(statut)) {
            return StatutCommande.EXPEDIEE;
        }
        if (LivraisonStatutEvent.LIVREE.equals(statut)) {
            return StatutCommande.LIVREE;
        }
        return null;
    }

    private Mono<Void> avancer(UUID commandeId, StatutCommande courant, StatutCommande cible,
                               LivraisonStatutEvent event) {
        int rangCourant = PARCOURS.indexOf(courant);
        int rangCible = PARCOURS.indexOf(cible);

        if (rangCourant < 0) {
            // Hors parcours logistique : non payée (A_PAYER), annulée, ou
            // retour/remboursée/clôturée (après livraison). On n'encaisse jamais une
            // commande ici, et un rejeu tardif ne doit RIEN rouvrir ni écraser.
            log.info("Commande {} au statut {} : hors parcours, statut de livraison {} ignoré",
                    commandeId, courant, event.statut());
            return Mono.empty();
        }
        if (rangCible <= rangCourant) {
            // Déjà à ce stade ou au-delà : rejeu ou événement en retard, rien à faire.
            log.debug("Commande {} déjà au statut {} (>= cible {}) : rien à faire",
                    commandeId, courant, cible);
            return Mono.empty();
        }

        // On ne franchit que les étapes manquantes, dans l'ordre, chacune par le
        // point d'entrée unique des transitions pilotées. Un refus (course,
        // commande disparue entre-temps) est absorbé : il n'y a plus rien à faire
        // pour cette étape et ce n'est pas une panne.
        return Flux.fromIterable(PARCOURS.subList(rangCourant + 1, rangCible + 1))
                .concatMap(etape -> commandes.fairePasserA(commandeId, etape,
                                EMETTEUR, RoleDeTransition.SYSTEME, motif(etape))
                        .doOnSuccess(c -> log.info("Commande {} passée à {} (livraison {})",
                                commandeId, etape, event.livraisonId()))
                        .onErrorResume(OrderException.class, e -> {
                            log.info("Commande {} : étape {} sans effet ({})",
                                    commandeId, etape, e.getMessage());
                            return Mono.empty();
                        }))
                .then();
    }

    private static String motif(StatutCommande etape) {
        return switch (etape) {
            case PREPAREE -> "Colis confié à la livraison";
            case EXPEDIEE -> "Départ en livraison constaté";
            case LIVREE -> "Remise constatée par l'acheteur (OTP)";
            default -> "Transition logistique";
        };
    }
}
