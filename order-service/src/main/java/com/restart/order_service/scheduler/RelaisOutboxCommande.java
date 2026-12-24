package com.restart.order_service.scheduler;

import com.restart.order_service.entities.CommandeOutbox;
import com.restart.order_service.repository.CommandeOutboxRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;

/**
 * Publie les événements en attente dans {@code commande_outbox}, puis marque
 * chaque ligne envoyée.
 *
 * <h2>Pourquoi un relais, et non une publication dans la transaction</h2>
 *
 * {@link com.restart.order_service.service.impl.EmetteurCommandePayee} écrit
 * l'événement {@code order.paid} dans la MÊME transaction que le passage
 * {@code PAYEE}. Publier sur Kafka depuis cette transaction ré-introduirait le
 * défaut qu'on veut éviter : la transaction s'engage mais le courtier est
 * indisponible, et delivery ne crée jamais la livraison. On publie donc APRÈS
 * l'engagement, ici, à partir d'une table durable. Tant que la publication
 * échoue, la ligne reste {@code envoye=false} et sera retentée au passage
 * suivant.
 *
 * <h2>Au moins une fois, jamais zéro</h2>
 *
 * On ne marque {@code envoye=true} qu'APRÈS un accusé du courtier. Si le service
 * tombe entre la publication et le marquage, la ligne repart au passage suivant
 * — l'événement peut donc partir deux fois. C'est voulu : delivery est
 * idempotent (inbox + {@code commande_id} UNIQUE), alors que « zéro fois »
 * signifierait une commande payée sans livraison.
 *
 * <h2>Les erreurs sont absorbées PAR LIGNE</h2>
 *
 * Une ligne qui résiste (courtier momentanément indisponible) ne doit pas
 * bloquer les suivantes. On incrémente son compteur de tentatives et on
 * poursuit ; elle reviendra d'elle-même.
 */
@Component
public class RelaisOutboxCommande {

    private static final Logger log = LoggerFactory.getLogger(RelaisOutboxCommande.class);

    private final CommandeOutboxRepository outbox;
    private final KafkaSender<String, String> commandePayeeKafkaSender;
    private final int plafond;

    /**
     * @param commandePayeeKafkaSender nommé pour correspondre au bean dédié —
     *     order-service déclare plusieurs {@code KafkaSender<String,String>}
     *     (erasure, notification, commande payée), départagés par le nom.
     */
    public RelaisOutboxCommande(CommandeOutboxRepository outbox,
                                KafkaSender<String, String> commandePayeeKafkaSender,
                                @Value("${order.outbox.plafond:200}") int plafond) {
        this.outbox = outbox;
        this.commandePayeeKafkaSender = commandePayeeKafkaSender;
        this.plafond = plafond;
    }

    /**
     * {@code fixedDelayString} : le délai court APRÈS la fin du passage
     * précédent, pour qu'un passage lent n'en déclenche pas un second en
     * parallèle sur les mêmes lignes.
     */
    @Scheduled(fixedDelayString = "${order.outbox.intervalle-ms:5000}",
            initialDelayString = "${order.outbox.intervalle-ms:5000}")
    public void publierEnAttente() {
        outbox.aEnvoyer(plafond)
                .concatMap(this::publierUneLigne)
                .count()
                .subscribe(
                        publiees -> {
                            if (publiees > 0) {
                                log.info("Relais outbox : {} événement(s) order.paid publié(s)",
                                        publiees);
                            }
                        },
                        erreur -> log.error("Relais outbox interrompu", erreur));
    }

    private Mono<CommandeOutbox> publierUneLigne(CommandeOutbox ligne) {
        ProducerRecord<String, String> enregistrement =
                new ProducerRecord<>(ligne.getTopic(), ligne.getCle(), ligne.getPayload());

        return commandePayeeKafkaSender
                .send(Mono.just(SenderRecord.create(enregistrement, ligne.getId())))
                .then(outbox.marquerEnvoye(ligne.getId()).thenReturn(ligne))
                // Absorbée PAR LIGNE : on note la tentative et on poursuit. La
                // ligne reste envoye=false et repartira au prochain passage.
                .onErrorResume(erreur -> {
                    log.warn("Publication de l'événement order.paid échouée pour la commande {} : {}",
                            ligne.getCommandeId(), erreur.getClass().getSimpleName());
                    return outbox.incrementerTentatives(ligne.getId()).then(Mono.empty());
                });
    }
}
