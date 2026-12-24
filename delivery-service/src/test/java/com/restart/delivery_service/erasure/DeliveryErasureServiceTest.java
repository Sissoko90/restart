package com.restart.delivery_service.erasure;

import com.restart.delivery_service.repository.InvitationLivreurRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.TraceLivraisonRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'effacement RGPD côté delivery : on ANONYMISE, on ne supprime pas, et on
 * rapporte un COMPTE — y compris zéro.
 *
 * <h2>Pourquoi tester le compte</h2>
 *
 * Le compte alimente le registre de preuve (art. 5.2 : démontrer la conformité).
 * Un service qui ne détient rien doit accuser avec 0, pas rester muet : la
 * somme des deux anonymisations doit donc TOUJOURS émettre, même nulle.
 */
@DisplayName("DeliveryErasureService — anonymise et compte (acheteur + livreur + partenaire)")
class DeliveryErasureServiceTest {

    private static final String SUJET = "sub-a-effacer";

    private LivraisonRepository livraisons;
    private LivreurRepository livreurs;
    private PartenaireRepository partenaires;
    private InvitationLivreurRepository invitations;
    private TraceLivraisonRepository traces;
    private DeliveryErasureService service;

    @BeforeEach
    void preparer() {
        livraisons = mock(LivraisonRepository.class);
        livreurs = mock(LivreurRepository.class);
        partenaires = mock(PartenaireRepository.class);
        invitations = mock(InvitationLivreurRepository.class);
        traces = mock(TraceLivraisonRepository.class);
        service = new DeliveryErasureService(livraisons, livreurs, partenaires, invitations, traces);
    }

    @Test
    @DisplayName("additionne missions, profil livreur, adhésion partenaire, invitations ET points de piste, et appelle les cinq")
    void additionneLesCinq() {
        when(livraisons.anonymiserDestinationPour(eq(SUJET))).thenReturn(Mono.just(3));
        when(livreurs.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(1));
        when(partenaires.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(1));
        when(invitations.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(2));
        when(traces.marquerEffaceePour(eq(SUJET))).thenReturn(Mono.just(2));
        when(traces.supprimerPour(eq(SUJET))).thenReturn(Mono.just(5));

        StepVerifier.create(service.erase(SUJET))
                .expectNext(12)
                .verifyComplete();

        verify(livraisons).anonymiserDestinationPour(SUJET);
        verify(livreurs).anonymiserPour(SUJET);
        verify(partenaires).anonymiserPour(SUJET);
        verify(invitations).anonymiserPour(SUJET);
        // Le marqueur anti-recréation est posé AVANT la suppression des points :
        // sans cet ordre, un relevé en vol pourrait recréer un point effacé.
        InOrder ordre = inOrder(traces);
        ordre.verify(traces).marquerEffaceePour(SUJET);
        ordre.verify(traces).supprimerPour(SUJET);
    }

    /**
     * Une personne inconnue de delivery : 0 + 0 = 0, mais le {@code Mono} émet
     * bien (il ne reste pas vide), sinon le listener n'accuserait jamais et
     * auth-service croirait delivery en panne.
     */
    @Test
    @DisplayName("rien à effacer rend 0 (et émet, pour que l'accusé parte)")
    void rienAEffacerRendZero() {
        when(livraisons.anonymiserDestinationPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(livreurs.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(partenaires.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(invitations.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(traces.marquerEffaceePour(eq(SUJET))).thenReturn(Mono.just(0));
        when(traces.supprimerPour(eq(SUJET))).thenReturn(Mono.just(0));

        StepVerifier.create(service.erase(SUJET))
                .expectNext(0)
                .verifyComplete();
    }
}
