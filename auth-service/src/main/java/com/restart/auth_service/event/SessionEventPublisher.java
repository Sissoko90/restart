package com.restart.auth_service.event;

import com.restart.commons.session.SessionRevokedEvent;
import com.restart.commons.session.SessionTopics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;

import java.time.Duration;

/**
 * Publie les révocations de session liées à un appareil, pour que
 * notification-service cesse de pousser vers l'appareil quitté.
 *
 * <h2>Best-effort, à la différence de l'effacement</h2>
 *
 * {@code ErasurePublisher} fait REMONTER son erreur : une demande d'effacement
 * perdue laisse des données que la personne croit supprimées. Ici, c'est
 * l'inverse : la session est DÉJÀ révoquée côté auth quand on publie. Si la
 * publication échoue, la déconnexion reste valide — seul le nettoyage du jeton
 * push est reporté (le jeton finira purgé par dormance, et un
 * {@code UNREGISTERED} de FCM le retirera au premier envoi mort). Faire échouer
 * une déconnexion parce que Kafka hoquette serait une faute.
 *
 * <h2>Publication bornée dans le temps</h2>
 *
 * L'appel se fait dans la transaction de révocation (R2DBC). Un broker lent la
 * tiendrait ouverte : on borne donc la publication par un {@code timeout} court,
 * dont l'expiration retombe sur le même repli best-effort. La publication reste
 * AVANT le commit — un commit qui échouerait ensuite aurait fait purger un jeton
 * push à tort, mais le client le ré-enregistre à sa prochaine connexion (pas de
 * perte d'accès). Un vrai découplage (outbox / hook après commit) reste un
 * chantier ouvert si ce reste devient gênant.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SessionEventPublisher {

    private final KafkaSender<String, Object> reactiveKafkaSender;

    public Mono<Void> publishRevoked(SessionRevokedEvent event) {
        ProducerRecord<String, Object> record = new ProducerRecord<>(
                SessionTopics.SESSION_REVOKED,
                // Clé = le porteur : toutes ses révocations vont sur la même
                // partition et sont donc consommées dans l'ordre.
                event.userId(),
                event);

        return reactiveKafkaSender
                .send(Mono.just(SenderRecord.create(record, event.userId())))
                .doOnNext(resultat -> log.info(
                        "Révocation de session publiée pour un appareil du porteur {}",
                        event.userId()))
                .doOnError(erreur -> log.warn(
                        "Publication de la révocation de session impossible (nettoyage "
                                + "push reporté) : {}", erreur.getMessage()))
                // Borne la durée tenue dans la transaction de révocation : un
                // broker injoignable ne doit pas la garder ouverte. L'expiration
                // retombe sur le repli best-effort ci-dessous.
                .timeout(Duration.ofSeconds(2))
                // Best-effort : l'échec (ou le dépassement) de publication ne doit
                // pas faire échouer la déconnexion, déjà effective côté auth.
                .onErrorResume(erreur -> Mono.empty())
                .then();
    }
}
