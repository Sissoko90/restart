package com.restart.delivery_service.service;

import com.restart.delivery_service.client.ClientMarket;
import com.restart.delivery_service.client.ClientMedia;
import com.restart.delivery_service.client.ClientMedia.PiecesVerdict;
import com.restart.delivery_service.dto.request.AdhesionRequests.DecisionApprobation;
import com.restart.delivery_service.dto.request.AdhesionRequests.DemandeAdhesion;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.repository.PartenaireRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'adhésion sur ses invariants : un compte ne porte qu'UNE demande, une demande
 * neuve naît EN ATTENTE et inactive, et on ne tranche pas deux fois.
 */
@DisplayName("AdhesionPartenaireService — unicité, état initial et décision")
class AdhesionPartenaireServiceTest {

    private PartenaireRepository partenaires;
    private ClientMedia media;
    private ClientMarket market;
    private AdhesionPartenaireService service;

    @BeforeEach
    void init() {
        partenaires = mock(PartenaireRepository.class);
        media = mock(ClientMedia.class);
        market = mock(ClientMarket.class);
        // Par défaut, le compte ne tient PAS de boutique (ni au dépôt, ni au
        // recontrôle d'approbation). Un test dédié re-stubbe à true.
        when(market.possedeBoutique(anyString())).thenReturn(Mono.just(false));
        service = new AdhesionPartenaireService(partenaires, media, market, "RCCM,NIF");
    }

    private DemandeAdhesion demande() {
        return new DemandeAdhesion("Rapido SARL", "contact@rapido.ml", "+22370000009", null,
                AdhesionPartenaireService.VERSION_CONDITIONS);
    }

    @Test
    @DisplayName("un compte avec déjà une adhésion est refusé (409) et rien n'est écrit")
    void adhesionDejaDeposee() {
        when(partenaires.existsByAuthUserId("u-rapido")).thenReturn(Mono.just(true));

        StepVerifier.create(service.deposerDemande("u-rapido", demande()))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(partenaires, never()).save(any());
    }

    @Test
    @DisplayName("une demande neuve naît EN ATTENTE, inactive, rattachée au compte")
    void demandeNeuve() {
        when(partenaires.existsByAuthUserId("u-neuf")).thenReturn(Mono.just(false));
        when(market.possedeBoutique("u-neuf")).thenReturn(Mono.just(false));
        when(partenaires.save(any())).thenAnswer(inv -> {
            Partenaire p = inv.getArgument(0);
            p.setId(UUID.randomUUID());
            return Mono.just(p);
        });

        StepVerifier.create(service.deposerDemande("u-neuf", demande()))
                .assertNext(a -> {
                    assertThat(a.id()).isNotNull();
                    assertThat(a.statut()).isEqualTo(StatutPartenaire.EN_ATTENTE.name());
                    assertThat(a.actif()).isFalse();
                    assertThat(a.nom()).isEqualTo("Rapido SARL");
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("une version de conditions périmée (ou absente) est refusée (400) sans toucher au dépôt")
    void adhesionRefuseeSiConsentementPerime() {
        DemandeAdhesion perimee = new DemandeAdhesion("Rapido SARL", "contact@rapido.ml",
                "+22370000009", null, "2000-01-01");

        StepVerifier.create(service.deposerDemande("u-rapido", perimee))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        verify(partenaires, never()).existsByAuthUserId(anyString());
        verify(partenaires, never()).save(any());
    }

    @Test
    @DisplayName("un compte qui tient une boutique est refusé (409) et rien n'est écrit")
    void adhesionRefuseeSiBoutique() {
        when(partenaires.existsByAuthUserId("u-vendeur")).thenReturn(Mono.just(false));
        when(market.possedeBoutique("u-vendeur")).thenReturn(Mono.just(true));

        StepVerifier.create(service.deposerDemande("u-vendeur", demande()))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(partenaires, never()).save(any());
    }

    @Test
    @DisplayName("approuver une adhésion déjà tranchée (0 ligne, mais existante) répond 409")
    void approuverDejaTranchee() {
        UUID id = UUID.randomUUID();
        // L'UPDATE gardé (statut = 'EN_ATTENTE') ne touche aucune ligne,
        // mais la ligne existe (déjà approuvée ou refusée).
        when(partenaires.approuver(any(), any(), any(), any(), any())).thenReturn(Mono.just(0));
        Partenaire deja = new Partenaire();
        deja.setId(id);
        deja.setStatut(StatutPartenaire.APPROUVE);
        when(partenaires.findById(id)).thenReturn(Mono.just(deja));

        StepVerifier.create(service.approuver(id, new DecisionApprobation(null, 1500L, null), "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();
    }

    @Test
    @DisplayName("approuver avec des pièces manquantes répond 409 et n'écrit pas")
    void approuverPiecesManquantes() {
        UUID id = UUID.randomUUID();
        Partenaire enAttente = new Partenaire();
        enAttente.setId(id);
        enAttente.setAuthUserId("u-sans-rccm");
        enAttente.setStatut(StatutPartenaire.EN_ATTENTE);
        when(partenaires.findById(id)).thenReturn(Mono.just(enAttente));
        when(media.piecesManquantes(eq("u-sans-rccm"), any()))
                .thenReturn(Mono.just(new PiecesVerdict(false, List.of("RCCM"))));

        StepVerifier.create(service.approuver(id, new DecisionApprobation(null, 1500L, null), "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(partenaires, never()).approuver(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("approuver avec pièces complètes écrit et rend le partenaire")
    void approuverPiecesCompletes() {
        UUID id = UUID.randomUUID();
        Partenaire enAttente = new Partenaire();
        enAttente.setId(id);
        enAttente.setAuthUserId("u-complet");
        enAttente.setStatut(StatutPartenaire.EN_ATTENTE);
        when(partenaires.findById(id)).thenReturn(Mono.just(enAttente));
        when(media.piecesManquantes(eq("u-complet"), any()))
                .thenReturn(Mono.just(new PiecesVerdict(true, List.of())));
        when(partenaires.approuver(eq(id), any(), any(), any(), eq("admin-1")))
                .thenReturn(Mono.just(1));

        StepVerifier.create(service.approuver(id, new DecisionApprobation(null, 1500L, null), "admin-1"))
                .assertNext(d -> assertThat(d.id()).isEqualTo(id))
                .verifyComplete();

        verify(partenaires).approuver(eq(id), any(), any(), any(), eq("admin-1"));
    }

    @Test
    @DisplayName("approuver refuse (409) si le compte tient une boutique (recontrôle TOCTOU)")
    void approuverRefuseSiBoutique() {
        UUID id = UUID.randomUUID();
        Partenaire enAttente = new Partenaire();
        enAttente.setId(id);
        enAttente.setAuthUserId("u-a-boutique");
        enAttente.setStatut(StatutPartenaire.EN_ATTENTE);
        when(partenaires.findById(id)).thenReturn(Mono.just(enAttente));
        when(market.possedeBoutique("u-a-boutique")).thenReturn(Mono.just(true));
        // Assemblé mais jamais souscrit (le contrôle boutique erre d'abord) :
        // un Mono non nul suffit à éviter un NPE d'assemblage sur le mock.
        when(media.piecesManquantes(eq("u-a-boutique"), any()))
                .thenReturn(Mono.just(new PiecesVerdict(true, List.of())));

        StepVerifier.create(service.approuver(id, new DecisionApprobation(null, 1500L, null), "admin-1"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(partenaires, never()).approuver(any(), any(), any(), any(), any());
    }
}
