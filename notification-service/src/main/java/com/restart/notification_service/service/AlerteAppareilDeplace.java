package com.restart.notification_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.notification.CanalDeNotification;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Avertit l'ANCIEN titulaire quand un jeton push change de compte.
 *
 * <h2>La faille que ce composant ferme</h2>
 *
 * {@code POST /api/v1/notifications/appareils} ecrit le jeton en
 * {@code ON CONFLICT (jeton) DO UPDATE SET destinataire_id} : reenregistrer le
 * jeton d'un autre compte en PREND la ligne. Le transfert est legitime (une
 * seconde personne se connecte sur le meme telephone, FCM rend le meme jeton),
 * mais il etait SILENCIEUX — l'ancien titulaire cessait de recevoir ses
 * notifications, dont ses alertes de securite, sans jamais le savoir. Un
 * attaquant qui rejoue un jeton intercepte detournait ainsi les push de sa
 * victime sans bruit (pentest 2026-12-31).
 *
 * <h2>Alerter, et non interdire</h2>
 *
 * Le transfert reste autorise : le cas du telephone revendu ou reinitialise est
 * reel. On rend seulement l'operation VISIBLE a celui qui la subit, par le meme
 * patron que les autres alertes de securite — une trace que l'attaquant ne peut
 * pas effacer.
 *
 * <h2>Pourquoi Kafka et non un appel direct a l'orchestrateur</h2>
 *
 * L'alerte emprunte le sujet {@code notification.demandee}, que le listener de
 * ce service consomme deja. Trois raisons :
 *
 * <ul>
 *   <li><b>Non-blocage</b> : l'enregistrement de l'appareil ne doit pas attendre
 *       un envoi SMTP. La publication Kafka est breve ; la remise se fait plus
 *       tard, hors du chemin requete ;</li>
 *   <li><b>Durabilite</b> : si la remise echoue, la demande reste dans la file
 *       plutot que de disparaitre dans un {@code .subscribe()} detache — le
 *       defaut que ce depot a deja corrige ailleurs ;</li>
 *   <li><b>Un seul orchestrateur</b> : repli entre canaux, consentement et
 *       boite de reception restent au meme endroit.</li>
 * </ul>
 *
 * <h2>Pas de PUSH, pas de SMS</h2>
 *
 * Les canaux sont COURRIEL + IN_APP + WEBSOCKET. PUSH est volontairement exclu :
 * il viserait precisement l'appareil qui vient de passer a l'autre compte, donc
 * remettrait l'alerte a l'attaquant. SMS est exclu comme pour les autres alertes
 * riches (cout, et l'alerte doit laisser une trace consultable).
 *
 * <h2>Best-effort</h2>
 *
 * Une panne de Kafka ne doit jamais faire echouer l'enregistrement de
 * l'appareil : l'erreur est journalisee par son type, puis avalee.
 */
@Component
public class AlerteAppareilDeplace {

    private static final Logger log = LoggerFactory.getLogger(AlerteAppareilDeplace.class);

    private static final String MODELE = "securite.appareil-deplace";
    private static final String SERVICE_EMETTEUR = "notification-service";

    /** COURRIEL + IN_APP + WEBSOCKET. Jamais PUSH (viserait l'appareil parti). */
    private static final List<CanalDeNotification> CANAUX = List.of(
            CanalDeNotification.COURRIEL,
            CanalDeNotification.IN_APP,
            CanalDeNotification.WEBSOCKET);

    private final KafkaSender<String, String> emetteur;
    private final ObjectMapper jackson;

    public AlerteAppareilDeplace(KafkaSender<String, String> kafkaSender,
                                 ObjectMapper objectMapper) {
        this.emetteur = kafkaSender;
        this.jackson = objectMapper;
    }

    /**
     * Alerte l'ancien titulaire SI le jeton a reellement change de compte.
     *
     * <p>Sans effet dans les cas ordinaires : aucun ancien titulaire (jeton
     * neuf) ou meme titulaire (simple rafraichissement au demarrage de
     * l'application). C'est ce qui evite d'alerter a chaque ouverture.
     *
     * @param ancienProprietaire le {@code sub} du titulaire precedent, ou
     *                           {@code null}/vide si le jeton etait inconnu
     * @param nouveauProprietaire le {@code sub} du porteur courant
     * @param plateforme          la plateforme de l'appareil TELLE QU'ELLE ETAIT
     *                           enregistree (celle de la victime), et non celle
     *                           declaree par le nouveau porteur : lui la controle
     * @return toujours {@code Mono<Void>} ; ne signale jamais d'erreur
     */
    public Mono<Void> signalerSiTransfert(String ancienProprietaire,
                                          String nouveauProprietaire,
                                          String plateforme) {
        if (ancienProprietaire == null || ancienProprietaire.isBlank()
                || ancienProprietaire.equals(nouveauProprietaire)) {
            return Mono.empty();
        }

        DemandeDeNotification demande = new DemandeDeNotification(
                UUID.randomUUID(),
                ancienProprietaire,
                CANAUX,
                MODELE,
                // Aucune coordonnee ni aucun identifiant d'appareil : seule la
                // plateforme, qui suffit a reconnaitre l'appareil sans fuite.
                Map.of("circonstances", "Appareil concerne : " + plateforme + "."),
                DemandeDeNotification.Urgence.CRITIQUE,
                SERVICE_EMETTEUR,
                null,
                Instant.now());

        return Mono.fromCallable(() -> jackson.writeValueAsString(demande))
                .map(json -> new ProducerRecord<String, String>(
                        SujetsNotification.DEMANDE, ancienProprietaire, json))
                .flatMapMany(enregistrement -> emetteur.send(Mono.just(
                        SenderRecord.create(enregistrement, demande.demandeId()))))
                .doOnComplete(() -> log.info(
                        "Alerte 'appareil deplace' emise vers l'ancien titulaire"))
                .doOnError(erreur -> log.error(
                        "Alerte 'appareil deplace' non emise ({}) — enregistrement "
                                + "maintenu malgre tout",
                        erreur.getClass().getSimpleName()))
                // Best-effort : l'enregistrement de l'appareil ne doit pas echouer
                // parce que son alerte n'est pas partie.
                .onErrorResume(erreur -> Flux.empty())
                .then();
    }
}
