package com.restart.setting_service.service;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.AfficheRequest;
import com.restart.setting_service.entities.Affiche;
import com.restart.setting_service.repositories.AfficheRepository;
import com.restart.setting_service.service.impl.AfficheServiceImpl;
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
 * Tests des affiches de l'accueil.
 *
 * <p>Même patron que les bannières : signature groupée fail-open des images,
 * défauts du formulaire (ton hors liste → « promo », titre taillé, actif/ordre
 * par défaut) et 404 sur référence inconnue.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AfficheServiceImpl - Tests Unitaires")
class AfficheServiceImplTest {

    @Mock
    private AfficheRepository affiches;
    @Mock
    private ClientMedia media;

    private AfficheServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AfficheServiceImpl(affiches, media);
    }

    private Affiche entite(String titre, String imageDocumentId) {
        return Affiche.builder()
                .id(UUID.randomUUID())
                .titre(titre)
                .sousTitre("sous")
                .lien("https://exemple")
                .ton("info")
                .actif(Boolean.TRUE)
                .ordre(2)
                .imageDocumentId(imageDocumentId)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    // ================================================================
    // LECTURE + SIGNATURE DES IMAGES
    // ================================================================

    @Test
    @DisplayName("aAfficher : signe les images présentes, laisse null celles sans référence")
    void aAfficherSigneLesImages() {
        when(affiches.aAfficher(any(LocalDateTime.class)))
                .thenReturn(Flux.just(entite("Avec", "doc-1"), entite("Sans", null)));
        when(media.liensSignes(List.of("doc-1")))
                .thenReturn(Mono.just(Map.of("doc-1", "https://signe/doc-1")));

        StepVerifier.create(service.aAfficher().collectList())
                .assertNext(liste -> {
                    assertThat(liste).hasSize(2);
                    assertThat(liste.get(0).imageUrl()).isEqualTo("https://signe/doc-1");
                    assertThat(liste.get(1).imageUrl()).isNull();
                })
                .verifyComplete();

        verify(media).liensSignes(List.of("doc-1"));
    }

    @Test
    @DisplayName("toutes : aucune image → média jamais appelé")
    void toutesSansImage() {
        when(affiches.toutes()).thenReturn(Flux.just(entite("A", null)));

        StepVerifier.create(service.toutes().collectList())
                .assertNext(liste -> assertThat(liste).hasSize(1))
                .verifyComplete();

        verify(media, never()).liensSignes(anyList());
    }

    // ================================================================
    // CRÉATION
    // ================================================================

    @Test
    @DisplayName("créer : défauts appliqués (ton hors liste → promo, actif → true, ordre → 0)")
    void creerDefauts() {
        when(affiches.save(any(Affiche.class)))
                .thenAnswer(inv -> {
                    Affiche a = inv.getArgument(0);
                    a.setId(UUID.randomUUID());
                    return Mono.just(a);
                });

        AfficheRequest demande = new AfficheRequest(
                "  Titre  ", "  ", "  ", "bleu", null, null, null, null, null);

        StepVerifier.create(service.creer(demande))
                .assertNext(r -> {
                    assertThat(r.titre()).isEqualTo("Titre");
                    assertThat(r.sousTitre()).isNull();
                    assertThat(r.lien()).isNull();
                    assertThat(r.ton()).isEqualTo("promo");
                    assertThat(r.actif()).isTrue();
                    assertThat(r.ordre()).isEqualTo(0);
                    assertThat(r.imageUrl()).isNull();
                })
                .verifyComplete();

        ArgumentCaptor<Affiche> capt = ArgumentCaptor.forClass(Affiche.class);
        verify(affiches).save(capt.capture());
        assertThat(capt.getValue().getTon()).isEqualTo("promo");
        verify(media, never()).liensSignes(anyList());
    }

    @Test
    @DisplayName("créer : ton valide conservé, image signée, valeurs explicites gardées")
    void creerValeursExplicites() {
        when(affiches.save(any(Affiche.class)))
                .thenAnswer(inv -> {
                    Affiche a = inv.getArgument(0);
                    a.setId(UUID.randomUUID());
                    return Mono.just(a);
                });
        when(media.liensSignes(List.of("doc-7")))
                .thenReturn(Mono.just(Map.of("doc-7", "https://signe/doc-7")));

        AfficheRequest demande = new AfficheRequest(
                "Titre", "Sous", "https://lien", "warning", Boolean.FALSE, 4, null, null, "doc-7");

        StepVerifier.create(service.creer(demande))
                .assertNext(r -> {
                    assertThat(r.sousTitre()).isEqualTo("Sous");
                    assertThat(r.ton()).isEqualTo("warning");
                    assertThat(r.actif()).isFalse();
                    assertThat(r.ordre()).isEqualTo(4);
                    assertThat(r.imageUrl()).isEqualTo("https://signe/doc-7");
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
        Affiche existante = entite("Ancien", null);
        existante.setId(id);
        when(affiches.findById(id)).thenReturn(Mono.just(existante));
        when(affiches.save(any(Affiche.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        AfficheRequest demande = new AfficheRequest(
                "Nouveau", "NouveauSous", null, "info", Boolean.FALSE, 9, null, null, null);

        StepVerifier.create(service.modifier(id, demande))
                .assertNext(r -> {
                    assertThat(r.titre()).isEqualTo("Nouveau");
                    assertThat(r.sousTitre()).isEqualTo("NouveauSous");
                    assertThat(r.ordre()).isEqualTo(9);
                    assertThat(r.actif()).isFalse();
                })
                .verifyComplete();

        assertThat(existante.getTitre()).isEqualTo("Nouveau");
    }

    @Test
    @DisplayName("modifier : actif/ordre nuls → valeurs conservées")
    void modifierConserve() {
        UUID id = UUID.randomUUID();
        Affiche existante = entite("T", null);
        existante.setId(id);
        existante.setActif(Boolean.FALSE);
        existante.setOrdre(11);
        when(affiches.findById(id)).thenReturn(Mono.just(existante));
        when(affiches.save(any(Affiche.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        AfficheRequest demande = new AfficheRequest(
                "T", null, null, null, null, null, null, null, null);

        StepVerifier.create(service.modifier(id, demande))
                .assertNext(r -> {
                    assertThat(r.actif()).isFalse();
                    assertThat(r.ordre()).isEqualTo(11);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("modifier : référence inconnue → 404")
    void modifierInconnu() {
        UUID id = UUID.randomUUID();
        when(affiches.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.modifier(id,
                        new AfficheRequest("x", null, null, null, null, null, null, null, null)))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(affiches, never()).save(any());
    }

    // ================================================================
    // SUPPRESSION
    // ================================================================

    @Test
    @DisplayName("supprimer : référence connue → delete appelé")
    void supprimerConnu() {
        UUID id = UUID.randomUUID();
        Affiche existante = entite("T", null);
        existante.setId(id);
        when(affiches.findById(id)).thenReturn(Mono.just(existante));
        when(affiches.delete(existante)).thenReturn(Mono.empty());

        StepVerifier.create(service.supprimer(id)).verifyComplete();

        verify(affiches).delete(existante);
    }

    @Test
    @DisplayName("supprimer : référence inconnue → 404")
    void supprimerInconnu() {
        UUID id = UUID.randomUUID();
        when(affiches.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.supprimer(id))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(affiches, never()).delete(any());
    }

    // ================================================================
    // VERS-RÉPONSE : défauts sur champs nuls
    // ================================================================

    @Test
    @DisplayName("versReponse : actif/ordre nuls → false / 0")
    void versReponseDefauts() {
        Affiche brute = Affiche.builder()
                .id(UUID.randomUUID())
                .titre("T")
                .actif(null)
                .ordre(null)
                .build();
        when(affiches.toutes()).thenReturn(Flux.just(brute));

        StepVerifier.create(service.toutes())
                .assertNext(r -> {
                    assertThat(r.actif()).isFalse();
                    assertThat(r.ordre()).isEqualTo(0);
                })
                .verifyComplete();
    }
}
