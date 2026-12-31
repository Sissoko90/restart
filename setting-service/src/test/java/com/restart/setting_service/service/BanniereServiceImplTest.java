package com.restart.setting_service.service;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.BanniereRequest;
import com.restart.setting_service.dto.response.BanniereResponse;
import com.restart.setting_service.entities.Banniere;
import com.restart.setting_service.repositories.BanniereRepository;
import com.restart.setting_service.service.impl.BanniereServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests des bannières promotionnelles.
 *
 * <p>On verrouille trois mécanismes : la signature groupée fail-open des images
 * (un seul appel média, carte vide si aucune image), les défauts du formulaire
 * (ton hors liste → « promo », actif/ordre nuls → défauts), et le 404 sur
 * référence inconnue en modification/suppression.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("BanniereServiceImpl - Tests Unitaires")
class BanniereServiceImplTest {

    @Mock
    private BanniereRepository bannieres;
    @Mock
    private ClientMedia media;

    private BanniereServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BanniereServiceImpl(bannieres, media);
    }

    private Banniere entite(String message, String imageDocumentId) {
        return Banniere.builder()
                .id(UUID.randomUUID())
                .message(message)
                .lien("https://exemple/promo")
                .ton("info")
                .actif(Boolean.TRUE)
                .ordre(3)
                .imageDocumentId(imageDocumentId)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    // ================================================================
    // LECTURE + SIGNATURE DES IMAGES
    // ================================================================

    @Test
    @DisplayName("aAfficher : signe les images présentes en UN appel média")
    void aAfficherSigneLesImages() {
        Banniere avecImage = entite("Soldes", "doc-1");
        Banniere sansImage = entite("Infos", null);
        when(bannieres.aAfficher(any(LocalDateTime.class)))
                .thenReturn(Flux.just(avecImage, sansImage));
        when(media.liensSignes(List.of("doc-1")))
                .thenReturn(Mono.just(Map.of("doc-1", "https://signe/doc-1")));

        StepVerifier.create(service.aAfficher().collectList())
                .assertNext(liste -> {
                    assertThat(liste).hasSize(2);
                    BanniereResponse r1 = liste.get(0);
                    assertThat(r1.imageDocumentId()).isEqualTo("doc-1");
                    assertThat(r1.imageUrl()).isEqualTo("https://signe/doc-1");
                    // Sans référence d'image, l'URL signée reste nulle.
                    assertThat(liste.get(1).imageUrl()).isNull();
                })
                .verifyComplete();

        verify(media).liensSignes(List.of("doc-1"));
    }

    @Test
    @DisplayName("toutes : aucune image → média jamais appelé (économie de l'appel)")
    void toutesSansImageNAppellePasMedia() {
        when(bannieres.toutes()).thenReturn(Flux.just(entite("A", null), entite("B", null)));

        StepVerifier.create(service.toutes().collectList())
                .assertNext(liste -> assertThat(liste).hasSize(2))
                .verifyComplete();

        verify(media, never()).liensSignes(anyList());
    }

    @Test
    @DisplayName("aAfficher : liste vide → média jamais appelé")
    void aAfficherListeVide() {
        when(bannieres.aAfficher(any(LocalDateTime.class))).thenReturn(Flux.empty());

        StepVerifier.create(service.aAfficher()).verifyComplete();

        verify(media, never()).liensSignes(anyList());
    }

    // ================================================================
    // CRÉATION
    // ================================================================

    @Test
    @DisplayName("créer : défauts appliqués (ton hors liste → promo, actif → true, ordre → 0)")
    void creerApplicationDesDefauts() {
        when(bannieres.save(any(Banniere.class)))
                .thenAnswer(inv -> {
                    Banniere b = inv.getArgument(0);
                    b.setId(UUID.randomUUID());
                    return Mono.just(b);
                });

        BanniereRequest demande = new BanniereRequest(
                "  Grande vente  ", "  ", "rouge", null, null, null, null, null);

        StepVerifier.create(service.creer(demande))
                .assertNext(r -> {
                    assertThat(r.message()).isEqualTo("Grande vente");
                    // lien blanc → null (vide), ton inconnu → promo
                    assertThat(r.lien()).isNull();
                    assertThat(r.ton()).isEqualTo("promo");
                    assertThat(r.actif()).isTrue();
                    assertThat(r.ordre()).isEqualTo(0);
                    assertThat(r.imageUrl()).isNull();
                })
                .verifyComplete();

        ArgumentCaptor<Banniere> capt = ArgumentCaptor.forClass(Banniere.class);
        verify(bannieres).save(capt.capture());
        assertThat(capt.getValue().getMessage()).isEqualTo("Grande vente");
        assertThat(capt.getValue().getTon()).isEqualTo("promo");
        // Aucune image → la signature ne déclenche aucun appel média.
        verify(media, never()).liensSignes(anyList());
    }

    @Test
    @DisplayName("créer : ton valide conservé et image signée")
    void creerTonValideEtImageSignee() {
        when(bannieres.save(any(Banniere.class)))
                .thenAnswer(inv -> {
                    Banniere b = inv.getArgument(0);
                    b.setId(UUID.randomUUID());
                    return Mono.just(b);
                });
        when(media.liensSignes(List.of("doc-9")))
                .thenReturn(Mono.just(Map.of("doc-9", "https://signe/doc-9")));

        BanniereRequest demande = new BanniereRequest(
                "Promo", "https://lien", "warning", Boolean.FALSE, 5, null, null, "doc-9");

        StepVerifier.create(service.creer(demande))
                .assertNext(r -> {
                    assertThat(r.ton()).isEqualTo("warning");
                    assertThat(r.actif()).isFalse();
                    assertThat(r.ordre()).isEqualTo(5);
                    assertThat(r.lien()).isEqualTo("https://lien");
                    assertThat(r.imageUrl()).isEqualTo("https://signe/doc-9");
                })
                .verifyComplete();
    }

    // ================================================================
    // MODIFICATION
    // ================================================================

    @Test
    @DisplayName("modifier : référence connue → champs mis à jour")
    void modifierConnu() {
        UUID id = UUID.randomUUID();
        Banniere existante = entite("Ancien", "doc-old");
        existante.setId(id);
        when(bannieres.findById(id)).thenReturn(Mono.just(existante));
        when(bannieres.save(any(Banniere.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
        when(media.liensSignes(List.of("doc-new")))
                .thenReturn(Mono.just(Map.of("doc-new", "https://signe/doc-new")));

        BanniereRequest demande = new BanniereRequest(
                "Nouveau", null, "info", Boolean.FALSE, 7, null, null, "doc-new");

        StepVerifier.create(service.modifier(id, demande))
                .assertNext(r -> {
                    assertThat(r.message()).isEqualTo("Nouveau");
                    assertThat(r.ton()).isEqualTo("info");
                    assertThat(r.actif()).isFalse();
                    assertThat(r.ordre()).isEqualTo(7);
                    assertThat(r.imageUrl()).isEqualTo("https://signe/doc-new");
                })
                .verifyComplete();

        assertThat(existante.getMessage()).isEqualTo("Nouveau");
        assertThat(existante.getImageDocumentId()).isEqualTo("doc-new");
    }

    @Test
    @DisplayName("modifier : actif/ordre nuls → valeurs conservées")
    void modifierConserveQuandNul() {
        UUID id = UUID.randomUUID();
        Banniere existante = entite("Msg", null);
        existante.setId(id);
        existante.setActif(Boolean.FALSE);
        existante.setOrdre(42);
        when(bannieres.findById(id)).thenReturn(Mono.just(existante));
        when(bannieres.save(any(Banniere.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        BanniereRequest demande = new BanniereRequest(
                "Msg", null, "info", null, null, null, null, null);

        StepVerifier.create(service.modifier(id, demande))
                .assertNext(r -> {
                    assertThat(r.actif()).isFalse();
                    assertThat(r.ordre()).isEqualTo(42);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("modifier : référence inconnue → 404")
    void modifierInconnu() {
        UUID id = UUID.randomUUID();
        when(bannieres.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.modifier(id,
                        new BanniereRequest("x", null, null, null, null, null, null, null)))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(bannieres, never()).save(any());
    }

    // ================================================================
    // SUPPRESSION
    // ================================================================

    @Test
    @DisplayName("supprimer : référence connue → delete appelé")
    void supprimerConnu() {
        UUID id = UUID.randomUUID();
        Banniere existante = entite("Msg", null);
        existante.setId(id);
        when(bannieres.findById(id)).thenReturn(Mono.just(existante));
        when(bannieres.delete(existante)).thenReturn(Mono.empty());

        StepVerifier.create(service.supprimer(id)).verifyComplete();

        verify(bannieres).delete(existante);
    }

    @Test
    @DisplayName("supprimer : référence inconnue → 404")
    void supprimerInconnu() {
        UUID id = UUID.randomUUID();
        when(bannieres.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.supprimer(id))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(bannieres, never()).delete(any());
    }

    // ================================================================
    // VERS-RÉPONSE : défauts sur champs nuls
    // ================================================================

    @Test
    @DisplayName("versReponse : actif/ordre nuls → false / 0")
    void versReponseDefautsSurChampsNuls() {
        Banniere brute = Banniere.builder()
                .id(UUID.randomUUID())
                .message("Msg")
                .actif(null)
                .ordre(null)
                .build();
        when(bannieres.toutes()).thenReturn(Flux.just(brute));

        StepVerifier.create(service.toutes())
                .assertNext(r -> {
                    assertThat(r.actif()).isFalse();
                    assertThat(r.ordre()).isEqualTo(0);
                })
                .verifyComplete();
    }
}
