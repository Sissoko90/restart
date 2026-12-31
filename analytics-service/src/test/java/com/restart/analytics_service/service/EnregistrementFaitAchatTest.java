package com.restart.analytics_service.service;

import com.restart.analytics_service.entities.FaitAchat;
import com.restart.analytics_service.repository.FaitAchatRepository;
import com.restart.analytics_service.repository.InboxRepository;
import com.restart.commons.livraison.CommandePayeeEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'enregistrement d'un fait d'achat est IDEMPOTENT au rejeu Kafka.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * Kafka re-livre : le meme {@code order.paid} peut arriver deux fois (rebalance,
 * offset non acquitte). Le pivot d'idempotence est l'inbox —
 * {@code INSERT ... ON CONFLICT DO NOTHING} rend 1 la premiere fois, 0 ensuite —
 * et c'est lui, PAS une relecture de {@code fait_achat}, qui decide. La seule
 * preuve qui tienne est que {@code save} n'est appele qu'au premier passage : un
 * test du seul {@code Mono<Void>} de sortie ne verrait pas une seconde ecriture,
 * les deux passages completant « avec succes ».
 *
 * <p>On ne teste pas ici la contrainte UNIQUE de {@code fait_achat.commande_id}
 * (second verrou, cote base) : elle est verifiee par la migration, pas par un
 * mock. Ce test porte sur la DECISION du service.
 */
class EnregistrementFaitAchatTest {

    private final InboxRepository inbox = mock(InboxRepository.class);
    private final FaitAchatRepository faits = mock(FaitAchatRepository.class);
    private final PseudonymisationService pseudo = mock(PseudonymisationService.class);

    private final EnregistrementFaitAchat service =
            new EnregistrementFaitAchat(inbox, faits, pseudo);

    private static CommandePayeeEvent evenement(String commandeId) {
        return new CommandePayeeEvent(
                commandeId, "CMD-1", UUID.randomUUID().toString(), "acheteur-1",
                "Awa", "+223...", "ML", "Bamako", "rue 10", null, null, null,
                null, null, 1500L, "XOF", Instant.now());
    }

    @Test
    @DisplayName("premier passage : l'inbox accepte (1), le fait est enregistre une fois")
    void premierPassageEnregistre() {
        String commandeId = UUID.randomUUID().toString();
        when(inbox.enregistrerSiNouveau(eq(commandeId), any())).thenReturn(Mono.just(1));
        when(pseudo.pseudonymiser("acheteur-1")).thenReturn("pseudo-1");
        when(faits.save(any(FaitAchat.class)))
                .thenAnswer(a -> Mono.just(a.getArgument(0)));

        StepVerifier.create(service.enregistrer(evenement(commandeId)))
                .verifyComplete();

        verify(faits).save(any(FaitAchat.class));
    }

    @Test
    @DisplayName("rejeu : l'inbox absorbe (0), AUCUN second fait n'est ecrit")
    void rejeuNeCreePasDeDoublon() {
        String commandeId = UUID.randomUUID().toString();
        // Deuxieme livraison du MEME message : ON CONFLICT DO NOTHING rend 0.
        when(inbox.enregistrerSiNouveau(eq(commandeId), any())).thenReturn(Mono.just(0));

        StepVerifier.create(service.enregistrer(evenement(commandeId)))
                .verifyComplete();

        verify(faits, never()).save(any());
    }

    @Test
    @DisplayName("identifiant de commande illisible : absorbe, l'inbox n'est pas touchee")
    void identifiantIllisibleAbsorbe() {
        // Reference cassee (pas un UUID) : issue definitive pour ce message. On ne
        // consomme pas de cle d'inbox pour une reference qu'on ne pourra jamais
        // retrouver, et surtout on n'ecrit rien.
        StepVerifier.create(service.enregistrer(evenement("pas-un-uuid")))
                .verifyComplete();

        verify(inbox, never()).enregistrerSiNouveau(any(), any());
        verify(faits, never()).save(any());
    }
}
