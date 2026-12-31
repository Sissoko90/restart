package com.restart.delivery_service.service;

import com.restart.commons.livraison.LivraisonTopics;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.repository.InboxRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * L'écriture initiale d'une livraison, sous garde d'idempotence, en UNE
 * transaction.
 *
 * <h2>Pourquoi un bean à part</h2>
 *
 * La création doit être transactionnelle (garde inbox + {@code save} + inscription
 * de création indivisibles), mais les appels externes qui la précèdent (pickup
 * market, distance geo) ne doivent PAS être tenus dans la transaction. On isole
 * donc le geste purement base ici : {@code @Transactional} sur une méthode appelée
 * depuis UN AUTRE bean (l'auto-appel contournerait le proxy Spring et n'ouvrirait
 * aucune transaction).
 *
 * <h2>La garde d'idempotence</h2>
 *
 * {@code inbox.enregistrerSiNouveau(commandeId)} insère la clé {@code ON CONFLICT
 * DO NOTHING} : 0 ligne = événement déjà traité, on ABSORBE (Mono vide). Sinon on
 * crée la mission et on ouvre son registre. Tout dans la même transaction : si la
 * création échoue, la ligne inbox est annulée avec elle, et un rejeu retraitera.
 */
@Component
public class EnregistrementLivraison {

    private final InboxRepository inbox;
    private final LivraisonRepository livraisons;
    private final MachineDeLivraison machine;

    public EnregistrementLivraison(InboxRepository inbox, LivraisonRepository livraisons,
                                   MachineDeLivraison machine) {
        this.inbox = inbox;
        this.livraisons = livraisons;
        this.machine = machine;
    }

    /**
     * Crée la mission si l'événement de cette commande n'a pas déjà été traité.
     *
     * @return la mission créée, ou vide si l'événement était un doublon
     */
    @Transactional
    public Mono<Livraison> creerSiNouvelle(Livraison livraison, UUID commandeId) {
        return inbox.enregistrerSiNouveau(commandeId.toString(), LivraisonTopics.COMMANDE_PAYEE)
                .flatMap(nouveau -> {
                    if (nouveau == 0) {
                        return Mono.empty();
                    }
                    return livraisons.save(livraison)
                            .flatMap(saved -> machine.inscrireLaCreation(saved.getId(), "order-service")
                                    .thenReturn(saved));
                });
    }
}
