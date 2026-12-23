package com.restart.order_service.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.livraison.CommandePayeeEvent;
import com.restart.commons.livraison.LivraisonTopics;
import com.restart.order_service.entities.Commande;
import com.restart.order_service.entities.CommandeOutbox;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.repository.CommandeOutboxRepository;
import com.restart.order_service.service.MachineDeCommande;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.time.Instant;

/**
 * Fait passer une commande à {@code PAYEE} ET inscrit l'événement
 * {@code order.paid} dans l'outbox — en UNE transaction.
 *
 * <h2>Pourquoi un bean à part, et pourquoi {@code @Transactional} ici</h2>
 *
 * Le passage {@code PAYEE} et l'écriture de l'outbox doivent être
 * INDISSOCIABLES : si la commande devient payée mais que l'événement n'est pas
 * écrit, delivery ne crée jamais la livraison ; s'il est écrit mais que la
 * transition échoue, on annonce une livraison pour une commande non payée.
 * {@link MachineDeCommande#faireAvancer} est déjà {@code @Transactional}
 * (propagation REQUIRED) : l'appeler depuis cette méthode, elle aussi
 * {@code @Transactional}, les joint dans une SEULE transaction, et l'écriture
 * outbox qui suit s'y rattache. Bean distinct de {@code CommandeServiceImpl} :
 * un auto-appel contournerait le proxy et n'ouvrirait aucune transaction.
 *
 * <h2>Pas une publication Kafka directe</h2>
 *
 * On n'écrit qu'une LIGNE de base. {@code RelaisOutboxCommande} la publie
 * ensuite, hors transaction, puis la marque envoyée. Au pire l'événement part
 * deux fois : delivery est idempotent.
 */
@Component
public class EmetteurCommandePayee {

    private final MachineDeCommande machine;
    private final CommandeOutboxRepository outbox;
    private final ObjectMapper json;

    public EmetteurCommandePayee(MachineDeCommande machine,
                                 CommandeOutboxRepository outbox,
                                 ObjectMapper json) {
        this.machine = machine;
        this.outbox = outbox;
        this.json = json;
    }

    /**
     * @param commande la commande lue (son statut sert d'état attendu au verrou)
     * @return la commande rechargée, à {@code PAYEE}
     */
    @Transactional
    public Mono<Commande> marquerPayeeEtEmettre(Commande commande, String parQui,
                                                RoleDeTransition role, String motif) {
        return machine.faireAvancer(commande, StatutCommande.PAYEE, parQui, role, motif)
                .flatMap(apres -> inscrireLOutbox(apres).thenReturn(apres));
    }

    private Mono<CommandeOutbox> inscrireLOutbox(Commande c) {
        CommandePayeeEvent evenement = new CommandePayeeEvent(
                c.getId() == null ? null : c.getId().toString(),
                c.getNumero(),
                c.getBoutiqueId() == null ? null : c.getBoutiqueId().toString(),
                c.getAuthUserId(),
                c.getLivraisonDestinataire(),
                c.getLivraisonTelephone(),
                c.getLivraisonPays(),
                c.getLivraisonVille(),
                c.getLivraisonAdresse(),
                c.getLivraisonCommune(),
                c.getLivraisonQuartier(),
                c.getLivraisonInstructions(),
                c.getLivraisonLatitude(),
                c.getLivraisonLongitude(),
                c.getFraisLivraison(),
                c.getDevise(),
                Instant.now());

        final String payload;
        try {
            payload = json.writeValueAsString(evenement);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            // Un record plat ne devrait jamais échouer à la sérialisation. Si
            // cela arrivait, on NE confirme PAS la transition en silence : on
            // remonte, la transaction est annulée, et le message de paiement
            // sera rejoué (il n'a pas été acquitté).
            throw new IllegalStateException("Sérialisation de CommandePayeeEvent impossible", e);
        }

        CommandeOutbox ligne = new CommandeOutbox();
        ligne.setCommandeId(c.getId());
        ligne.setTypeEvenement("order.paid");
        ligne.setTopic(LivraisonTopics.COMMANDE_PAYEE);
        ligne.setCle(c.getId() == null ? null : c.getId().toString());
        ligne.setPayload(payload);
        ligne.setEnvoye(false);
        ligne.preparerAvantEcriture();
        // Aucun setId : l'identifiant est produit par la base (voir BaseEntity).
        return outbox.save(ligne);
    }
}
