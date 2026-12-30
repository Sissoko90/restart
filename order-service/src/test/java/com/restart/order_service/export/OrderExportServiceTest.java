package com.restart.order_service.export;

import com.restart.order_service.entities.Commande;
import com.restart.order_service.entities.Retour;
import com.restart.order_service.enums.MotifRetour;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.enums.StatutRetour;
import com.restart.order_service.repository.CommandeLigneRepository;
import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.repository.PanierLigneRepository;
import com.restart.order_service.repository.PanierRepository;
import com.restart.order_service.repository.RetourRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L'export RGPD part sous le compte de l'ACHETEUR : il ne doit pas lui rendre ce
 * que l'API lui masque. Un retour embarquait l'entité entière — donc l'identité
 * de l'agent qui a tranché et la version privée de la boutique. Ce test ferme
 * cette porte dérobée, et doit suivre la liste masquée par {@code construire}.
 */
class OrderExportServiceTest {

    private final CommandeRepository commandes = mock(CommandeRepository.class);
    private final CommandeLigneRepository lignesDeCommande = mock(CommandeLigneRepository.class);
    private final RetourRepository retours = mock(RetourRepository.class);
    private final PanierRepository paniers = mock(PanierRepository.class);
    private final PanierLigneRepository lignesDePanier = mock(PanierLigneRepository.class);

    private final OrderExportService service = new OrderExportService(
            commandes, lignesDeCommande, retours, paniers, lignesDePanier,
            JsonMapper.builder().build());

    @Test
    @DisplayName("l'export masque l'agent et la version du vendeur, mais garde la donnée de l'acheteur")
    void exportMasqueAgentEtVersionVendeur() {
        String acheteur = "acheteur-1";
        Commande commande = new Commande();
        commande.setId(UUID.randomUUID());
        commande.setNumero("CMD-261230-AAA111");
        commande.setAuthUserId(acheteur);
        commande.setStatut(StatutCommande.REMBOURSEE);
        commande.setMontantArticles(10000L);

        Retour retour = new Retour();
        retour.setId(UUID.randomUUID());
        retour.setCommandeId(commande.getId());
        retour.setDemandePar(acheteur);
        retour.setMotif(MotifRetour.ENDOMMAGE);
        retour.setStatut(StatutRetour.REMBOURSE);
        retour.setCommentaire("le colis est arrivé cassé");
        retour.setMotifDecision("remboursement accordé");
        // CE QUE L'ACHETEUR NE DOIT PAS VOIR :
        retour.setDecidePar("agent-sankadi-7");
        retour.setObservationVendeur("la boutique conteste la casse");
        retour.setObservationVendeurLe(LocalDateTime.now());
        retour.setObservationVendeurPreuves("media-ref-1\nmedia-ref-2");

        when(commandes.findByAuthUserIdOrderByCreatedAtDesc(acheteur)).thenReturn(Flux.just(commande));
        when(lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(any())).thenReturn(Flux.empty());
        when(retours.findByCommandeIdOrderByCreatedAtDesc(commande.getId())).thenReturn(Flux.just(retour));
        when(paniers.findByAuthUserId(acheteur)).thenReturn(Flux.empty());

        StepVerifier.create(service.exporter(acheteur))
                .assertNext(racine -> {
                    JsonNode retourExporte = racine.get("commandes").get(0).get("retours").get(0);

                    // Masqués : l'agent et la version de la boutique.
                    assertThat(retourExporte.has("decidePar")).isFalse();
                    assertThat(retourExporte.has("observationVendeur")).isFalse();
                    assertThat(retourExporte.has("observationVendeurLe")).isFalse();
                    assertThat(retourExporte.has("observationVendeurPreuves")).isFalse();

                    // Conservés : la donnée propre de l'acheteur.
                    assertThat(retourExporte.get("commentaire").asString())
                            .isEqualTo("le colis est arrivé cassé");
                    assertThat(retourExporte.get("motifDecision").asString())
                            .isEqualTo("remboursement accordé");
                    assertThat(retourExporte.get("demandePar").asString()).isEqualTo(acheteur);
                })
                .verifyComplete();
    }
}
