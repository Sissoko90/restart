package com.restart.order_service.livraison;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.livraison.LivraisonStatutEvent;
import com.restart.order_service.dto.response.CommandeResponse;
import com.restart.order_service.entities.Commande;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.service.ICommandeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.util.Collections;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Le pont livraison → commande, côté consommateur : on fige la traduction des
 * statuts, la MARCHE du parcours (la commande ne saute pas d'étape) et les deux
 * gardes de sécurité issues de la revue.
 *
 * <h2>Ce qui est vérifié</h2>
 * <ul>
 *   <li>{@code EN_LIVRAISON} fait marcher une commande payée jusqu'à {@code EXPEDIEE}
 *       (en passant par {@code PREPAREE}) ;</li>
 *   <li>{@code LIVREE} ne franchit QUE l'étape manquante depuis {@code EXPEDIEE} ;</li>
 *   <li>garde 1 — une commande {@code A_PAYER} n'est JAMAIS encaissée ici ;</li>
 *   <li>garde 2 — un rejeu de {@code LIVREE} sur une commande en {@code RETOUR_EN_COURS}
 *       n'écrase pas le retour ;</li>
 *   <li>un statut inconnu ou une commande introuvable ne déclenchent aucune transition.</li>
 * </ul>
 */
@DisplayName("LivraisonStatutListener — traduction, marche du parcours et gardes de sécurité")
class LivraisonStatutListenerTest {

    private ICommandeService commandes;
    private CommandeRepository commandeRepository;
    private LivraisonStatutListener listener;

    private UUID commandeId;
    private UUID livraisonId;

    @BeforeEach
    void preparer() {
        commandes = mock(ICommandeService.class);
        commandeRepository = mock(CommandeRepository.class);
        listener = new LivraisonStatutListener(
                Collections.emptyMap(), new ObjectMapper(), commandes, commandeRepository);

        commandeId = UUID.randomUUID();
        livraisonId = UUID.randomUUID();

        // Par défaut, toute transition demandée « réussit » (contenu non pertinent ici).
        when(commandes.fairePasserA(any(), any(), any(), any(), any()))
                .thenReturn(Mono.<CommandeResponse>empty());
    }

    private void commandeAu(StatutCommande statut) {
        Commande commande = new Commande();
        commande.setStatut(statut);
        when(commandeRepository.findById(eq(commandeId))).thenReturn(Mono.just(commande));
    }

    private LivraisonStatutEvent evenement(String statut) {
        return new LivraisonStatutEvent(commandeId.toString(), livraisonId.toString(),
                statut, Instant.now());
    }

    @Test
    @DisplayName("EN_LIVRAISON sur une commande PAYEE → PREPAREE puis EXPEDIEE (pas LIVREE)")
    void enLivraisonMarcheJusquaExpediee() {
        commandeAu(StatutCommande.PAYEE);

        StepVerifier.create(listener.traiter(evenement(LivraisonStatutEvent.EN_LIVRAISON)))
                .verifyComplete();

        verify(commandes).fairePasserA(eq(commandeId), eq(StatutCommande.PREPAREE),
                any(), eq(RoleDeTransition.SYSTEME), any());
        verify(commandes).fairePasserA(eq(commandeId), eq(StatutCommande.EXPEDIEE),
                any(), eq(RoleDeTransition.SYSTEME), any());
        verify(commandes, never()).fairePasserA(eq(commandeId), eq(StatutCommande.LIVREE),
                any(), any(), any());
    }

    @Test
    @DisplayName("LIVREE sur une commande EXPEDIEE → seule l'étape LIVREE est franchie")
    void livreeDepuisExpedieeNeFranchitQueLivree() {
        commandeAu(StatutCommande.EXPEDIEE);

        StepVerifier.create(listener.traiter(evenement(LivraisonStatutEvent.LIVREE)))
                .verifyComplete();

        verify(commandes).fairePasserA(eq(commandeId), eq(StatutCommande.LIVREE),
                any(), eq(RoleDeTransition.SYSTEME), any());
        verify(commandes, never()).fairePasserA(eq(commandeId), eq(StatutCommande.PREPAREE),
                any(), any(), any());
        verify(commandes, never()).fairePasserA(eq(commandeId), eq(StatutCommande.EXPEDIEE),
                any(), any(), any());
    }

    @Test
    @DisplayName("Garde 1 : EN_LIVRAISON sur une commande A_PAYER → aucune transition (pas d'encaissement)")
    void aPayerN_estJamaisEncaissee() {
        commandeAu(StatutCommande.A_PAYER);

        StepVerifier.create(listener.traiter(evenement(LivraisonStatutEvent.EN_LIVRAISON)))
                .verifyComplete();

        verify(commandes, never()).fairePasserA(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Garde 2 : LIVREE rejoué sur une commande RETOUR_EN_COURS → le retour n'est pas écrasé")
    void rejeuLivreeN_ecrasePasUnRetour() {
        commandeAu(StatutCommande.RETOUR_EN_COURS);

        StepVerifier.create(listener.traiter(evenement(LivraisonStatutEvent.LIVREE)))
                .verifyComplete();

        verify(commandes, never()).fairePasserA(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("LIVREE déjà livrée (rejeu) → rien à faire")
    void rejeuSurCommandeDejaLivree() {
        commandeAu(StatutCommande.LIVREE);

        StepVerifier.create(listener.traiter(evenement(LivraisonStatutEvent.LIVREE)))
                .verifyComplete();

        verify(commandes, never()).fairePasserA(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Statut de livraison inconnu → ni lecture ni transition")
    void statutInconnuIgnore() {
        StepVerifier.create(listener.traiter(evenement("PLANIFIEE")))
                .verifyComplete();

        verifyNoInteractions(commandeRepository);
        verify(commandes, never()).fairePasserA(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Commande introuvable → aucune transition")
    void commandeIntrouvable() {
        when(commandeRepository.findById(eq(commandeId))).thenReturn(Mono.empty());

        StepVerifier.create(listener.traiter(evenement(LivraisonStatutEvent.LIVREE)))
                .verifyComplete();

        verify(commandes, never()).fairePasserA(any(), any(), any(), any(), any());
    }
}
