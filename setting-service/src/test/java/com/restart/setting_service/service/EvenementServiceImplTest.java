package com.restart.setting_service.service;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.CreationEvenementRequest;
import com.restart.setting_service.dto.request.JourneesRequest;
import com.restart.setting_service.dto.request.MajEvenementRequest;
import com.restart.setting_service.dto.response.EvenementResponse;
import com.restart.setting_service.dto.response.JourneeResponse;
import com.restart.setting_service.entities.Evenement;
import com.restart.setting_service.entities.JourneeEvenement;
import com.restart.setting_service.repositories.EvenementRepository;
import com.restart.setting_service.repositories.JourneeEvenementRepository;
import com.restart.setting_service.service.impl.EvenementServiceImpl;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests des évènements commerciaux et de leur calendrier.
 *
 * <p>On verrouille : le statut DÉRIVÉ à la lecture (BROUILLON / PROGRAMME /
 * ACTIF / TERMINE), le slug dérivé puis rendu unique mais FIGÉ au renommage, la
 * signature groupée fail-open (évènement + journées en un appel), le filtrage
 * public des journées inactives, le remplacement COMPLET du calendrier et les
 * 404.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("EvenementServiceImpl - Tests Unitaires")
class EvenementServiceImplTest {

    @Mock
    private EvenementRepository evenements;
    @Mock
    private JourneeEvenementRepository journees;
    @Mock
    private ClientMedia media;

    private EvenementServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new EvenementServiceImpl(evenements, journees, media);
    }

    private Evenement evenement(String nom, String slug, boolean actif, String imageDocumentId) {
        return Evenement.builder()
                .id(UUID.randomUUID())
                .nom(nom)
                .slug(slug)
                .description("desc")
                .imageDocumentId(imageDocumentId)
                .actif(actif)
                .position(1)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private JourneeEvenement journee(UUID evId, boolean actif, String imageDocumentId, int ordre) {
        return JourneeEvenement.builder()
                .id(UUID.randomUUID())
                .evenementId(evId)
                .jour(LocalDate.of(2026, 12, 10 + ordre))
                .titre("case " + ordre)
                .imageDocumentId(imageDocumentId)
                .actif(actif)
                .ordre(ordre)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    // ================================================================
    // LECTURE PUBLIQUE : actifs / toutes (signature groupée)
    // ================================================================

    @Test
    @DisplayName("actifs : signe les images présentes en UN appel média")
    void actifsSigneLesImages() {
        when(evenements.actifs())
                .thenReturn(Flux.just(evenement("Noel", "noel", true, "doc-1"),
                        evenement("Sans", "sans", true, null)));
        when(media.liensSignes(List.of("doc-1")))
                .thenReturn(Mono.just(Map.of("doc-1", "https://signe/doc-1")));

        StepVerifier.create(service.actifs().collectList())
                .assertNext(liste -> {
                    assertThat(liste).hasSize(2);
                    assertThat(liste.get(0).imageUrl()).isEqualTo("https://signe/doc-1");
                    assertThat(liste.get(1).imageUrl()).isNull();
                    // La liste publique ne porte pas les journées.
                    assertThat(liste.get(0).journees()).isEmpty();
                })
                .verifyComplete();

        verify(media).liensSignes(List.of("doc-1"));
    }

    @Test
    @DisplayName("toutes : aucune image → média jamais appelé")
    void toutesSansImage() {
        when(evenements.toutes())
                .thenReturn(Flux.just(evenement("A", "a", true, null)));

        StepVerifier.create(service.toutes().collectList())
                .assertNext(liste -> assertThat(liste).hasSize(1))
                .verifyComplete();

        verify(media, never()).liensSignes(anyList());
    }

    // ================================================================
    // STATUT DÉRIVÉ
    // ================================================================

    @Test
    @DisplayName("statut : actif=false → BROUILLON")
    void statutBrouillon() {
        when(evenements.toutes())
                .thenReturn(Flux.just(evenement("X", "x", false, null)));

        StepVerifier.create(service.toutes())
                .assertNext(r -> {
                    assertThat(r.statut()).isEqualTo("BROUILLON");
                    assertThat(r.actif()).isFalse();
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("statut : fenêtre expirée → TERMINE")
    void statutTermine() {
        Evenement e = evenement("Passe", "passe", true, null);
        e.setFin(LocalDateTime.now().minusDays(1));
        when(evenements.toutes()).thenReturn(Flux.just(e));

        StepVerifier.create(service.toutes())
                .assertNext(r -> assertThat(r.statut()).isEqualTo("TERMINE"))
                .verifyComplete();
    }

    @Test
    @DisplayName("statut : début à venir → PROGRAMME")
    void statutProgramme() {
        Evenement e = evenement("Futur", "futur", true, null);
        e.setDebut(LocalDateTime.now().plusDays(3));
        when(evenements.toutes()).thenReturn(Flux.just(e));

        StepVerifier.create(service.toutes())
                .assertNext(r -> assertThat(r.statut()).isEqualTo("PROGRAMME"))
                .verifyComplete();
    }

    @Test
    @DisplayName("statut : actif, dans la fenêtre → ACTIF")
    void statutActif() {
        Evenement e = evenement("Encours", "encours", true, null);
        e.setDebut(LocalDateTime.now().minusDays(1));
        e.setFin(LocalDateTime.now().plusDays(1));
        when(evenements.toutes()).thenReturn(Flux.just(e));

        StepVerifier.create(service.toutes())
                .assertNext(r -> assertThat(r.statut()).isEqualTo("ACTIF"))
                .verifyComplete();
    }

    // ================================================================
    // DÉTAIL PAR SLUG (public) : filtrage des journées inactives
    // ================================================================

    @Test
    @DisplayName("parSlug : évènement actif → journées actives seules, images signées")
    void parSlugActifFiltreJourneesInactives() {
        Evenement e = evenement("Noel", "noel", true, "doc-ev");
        when(evenements.findBySlug("noel")).thenReturn(Mono.just(e));
        when(journees.findByEvenementIdOrderByOrdreAscJourAsc(e.getId()))
                .thenReturn(Flux.just(
                        journee(e.getId(), true, "doc-j1", 1),
                        journee(e.getId(), false, "doc-j2", 2)));
        when(media.liensSignes(anyList()))
                .thenReturn(Mono.just(Map.of(
                        "doc-ev", "https://signe/ev",
                        "doc-j1", "https://signe/j1")));

        StepVerifier.create(service.parSlug("noel"))
                .assertNext(r -> {
                    assertThat(r.imageUrl()).isEqualTo("https://signe/ev");
                    // La journée inactive est retirée pour le public.
                    assertThat(r.journees()).hasSize(1);
                    JourneeResponse j = r.journees().get(0);
                    assertThat(j.actif()).isTrue();
                    assertThat(j.imageUrl()).isEqualTo("https://signe/j1");
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("parSlug : évènement inactif → 404 (invisible au public)")
    void parSlugInactifEst404() {
        Evenement e = evenement("Cache", "cache", false, null);
        when(evenements.findBySlug("cache")).thenReturn(Mono.just(e));

        StepVerifier.create(service.parSlug("cache"))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(journees, never()).findByEvenementIdOrderByOrdreAscJourAsc(any());
    }

    @Test
    @DisplayName("parSlug : slug inconnu → 404")
    void parSlugInconnu() {
        when(evenements.findBySlug("absent")).thenReturn(Mono.empty());

        StepVerifier.create(service.parSlug("absent"))
                .expectError(ResponseStatusException.class)
                .verify();
    }

    @Test
    @DisplayName("parSlug : aucune image → média non appelé, journées quand même rendues")
    void parSlugSansImage() {
        Evenement e = evenement("Noel", "noel", true, null);
        when(evenements.findBySlug("noel")).thenReturn(Mono.just(e));
        when(journees.findByEvenementIdOrderByOrdreAscJourAsc(e.getId()))
                .thenReturn(Flux.just(journee(e.getId(), true, null, 1)));

        StepVerifier.create(service.parSlug("noel"))
                .assertNext(r -> assertThat(r.journees()).hasSize(1))
                .verifyComplete();

        verify(media, never()).liensSignes(anyList());
    }

    // ================================================================
    // DÉTAIL PAR ID (admin) : toutes les journées, inactives comprises
    // ================================================================

    @Test
    @DisplayName("parId : admin → toutes les journées (inactives comprises)")
    void parIdGardeJourneesInactives() {
        Evenement e = evenement("Noel", "noel", false, null);
        when(evenements.findById(e.getId())).thenReturn(Mono.just(e));
        when(journees.findByEvenementIdOrderByOrdreAscJourAsc(e.getId()))
                .thenReturn(Flux.just(
                        journee(e.getId(), true, null, 1),
                        journee(e.getId(), false, null, 2)));

        StepVerifier.create(service.parId(e.getId()))
                .assertNext(r -> assertThat(r.journees()).hasSize(2))
                .verifyComplete();
    }

    @Test
    @DisplayName("parId : id inconnu → 404")
    void parIdInconnu() {
        UUID id = UUID.randomUUID();
        when(evenements.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.parId(id))
                .expectError(ResponseStatusException.class)
                .verify();
    }

    // ================================================================
    // CRÉATION : slug dérivé, unicité, défauts
    // ================================================================

    @Test
    @DisplayName("créer : slug dérivé (accents retirés), défauts actif/position")
    void creerSlugDeriveEtDefauts() {
        when(evenements.findBySlug(anyString())).thenReturn(Mono.empty());
        when(evenements.save(any(Evenement.class)))
                .thenAnswer(inv -> {
                    Evenement e = inv.getArgument(0);
                    e.setId(UUID.randomUUID());
                    return Mono.just(e);
                });

        CreationEvenementRequest demande = new CreationEvenementRequest(
                "  Été Soldé !  ", null, null, null, null, null, null);

        StepVerifier.create(service.creer(demande))
                .assertNext(r -> {
                    assertThat(r.nom()).isEqualTo("Été Soldé !");
                    assertThat(r.slug()).isEqualTo("ete-solde");
                    assertThat(r.actif()).isTrue();
                    assertThat(r.position()).isEqualTo(0);
                    assertThat(r.statut()).isEqualTo("ACTIF");
                })
                .verifyComplete();

        ArgumentCaptor<Evenement> capt = ArgumentCaptor.forClass(Evenement.class);
        verify(evenements).save(capt.capture());
        assertThat(capt.getValue().getSlug()).isEqualTo("ete-solde");
        verify(media, never()).liensSignes(anyList());
    }

    @Test
    @DisplayName("créer : slug déjà pris → suffixe -2 (une URL publiée ne doit pas collisionner)")
    void creerSlugUniqueParSuffixe() {
        when(evenements.findBySlug("noel"))
                .thenReturn(Mono.just(evenement("Noel", "noel", true, null)));
        when(evenements.findBySlug("noel-2")).thenReturn(Mono.empty());
        when(evenements.save(any(Evenement.class)))
                .thenAnswer(inv -> {
                    Evenement e = inv.getArgument(0);
                    e.setId(UUID.randomUUID());
                    return Mono.just(e);
                });

        CreationEvenementRequest demande = new CreationEvenementRequest(
                "Noel", null, null, null, null, true, 4);

        StepVerifier.create(service.creer(demande))
                .assertNext(r -> {
                    assertThat(r.slug()).isEqualTo("noel-2");
                    assertThat(r.position()).isEqualTo(4);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("créer : nom sans caractère exploitable → slug de repli « evenement »")
    void creerSlugRepli() {
        when(evenements.findBySlug(anyString())).thenReturn(Mono.empty());
        when(evenements.save(any(Evenement.class)))
                .thenAnswer(inv -> {
                    Evenement e = inv.getArgument(0);
                    e.setId(UUID.randomUUID());
                    return Mono.just(e);
                });

        CreationEvenementRequest demande = new CreationEvenementRequest(
                "###", null, null, null, "doc-5", null, null);
        when(media.liensSignes(List.of("doc-5")))
                .thenReturn(Mono.just(Map.of("doc-5", "https://signe/doc-5")));

        StepVerifier.create(service.creer(demande))
                .assertNext(r -> {
                    assertThat(r.slug()).isEqualTo("evenement");
                    assertThat(r.imageUrl()).isEqualTo("https://signe/doc-5");
                })
                .verifyComplete();
    }

    // ================================================================
    // MODIFICATION : le nom change, le slug NON
    // ================================================================

    @Test
    @DisplayName("modifier : nom mis à jour mais slug FIGÉ")
    void modifierGardeLeSlug() {
        Evenement e = evenement("Ancien", "ancien-slug", true, null);
        when(evenements.findById(e.getId())).thenReturn(Mono.just(e));
        when(evenements.save(any(Evenement.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        MajEvenementRequest demande = new MajEvenementRequest(
                "Nouveau Nom", "d2", null, null, null, Boolean.FALSE, 8);

        StepVerifier.create(service.modifier(e.getId(), demande))
                .assertNext(r -> {
                    assertThat(r.nom()).isEqualTo("Nouveau Nom");
                    // Le slug ne bouge pas au renommage.
                    assertThat(r.slug()).isEqualTo("ancien-slug");
                    assertThat(r.actif()).isFalse();
                    assertThat(r.position()).isEqualTo(8);
                })
                .verifyComplete();

        assertThat(e.getSlug()).isEqualTo("ancien-slug");
        assertThat(e.getNom()).isEqualTo("Nouveau Nom");
    }

    @Test
    @DisplayName("modifier : actif/position nuls → conservés")
    void modifierConserveQuandNul() {
        Evenement e = evenement("N", "n", true, null);
        e.setActif(Boolean.FALSE);
        e.setPosition(13);
        when(evenements.findById(e.getId())).thenReturn(Mono.just(e));
        when(evenements.save(any(Evenement.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        MajEvenementRequest demande = new MajEvenementRequest(
                "N", null, null, null, null, null, null);

        StepVerifier.create(service.modifier(e.getId(), demande))
                .assertNext(r -> {
                    assertThat(r.actif()).isFalse();
                    assertThat(r.position()).isEqualTo(13);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("modifier : id inconnu → 404")
    void modifierInconnu() {
        UUID id = UUID.randomUUID();
        when(evenements.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.modifier(id,
                        new MajEvenementRequest("x", null, null, null, null, null, null)))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(evenements, never()).save(any());
    }

    // ================================================================
    // definirActif
    // ================================================================

    @Test
    @DisplayName("definirActif : bascule l'état et le reflète dans le statut")
    void definirActifBascule() {
        Evenement e = evenement("N", "n", false, null);
        when(evenements.findById(e.getId())).thenReturn(Mono.just(e));
        when(evenements.save(any(Evenement.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        StepVerifier.create(service.definirActif(e.getId(), true))
                .assertNext(r -> {
                    assertThat(r.actif()).isTrue();
                    assertThat(r.statut()).isEqualTo("ACTIF");
                })
                .verifyComplete();

        assertThat(e.getActif()).isTrue();
    }

    @Test
    @DisplayName("definirActif : id inconnu → 404")
    void definirActifInconnu() {
        UUID id = UUID.randomUUID();
        when(evenements.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.definirActif(id, true))
                .expectError(ResponseStatusException.class)
                .verify();
    }

    // ================================================================
    // SUPPRESSION (cascade explicite)
    // ================================================================

    @Test
    @DisplayName("supprimer : efface d'abord les journées puis l'évènement")
    void supprimerEffaceJourneesPuisEvenement() {
        Evenement e = evenement("N", "n", true, null);
        when(evenements.findById(e.getId())).thenReturn(Mono.just(e));
        when(journees.deleteByEvenementId(e.getId())).thenReturn(Mono.empty());
        when(evenements.delete(e)).thenReturn(Mono.empty());

        StepVerifier.create(service.supprimer(e.getId())).verifyComplete();

        verify(journees).deleteByEvenementId(e.getId());
        verify(evenements).delete(e);
    }

    @Test
    @DisplayName("supprimer : id inconnu → 404")
    void supprimerInconnu() {
        UUID id = UUID.randomUUID();
        when(evenements.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.supprimer(id))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(journees, never()).deleteByEvenementId(any());
        verify(evenements, never()).delete(any());
    }

    // ================================================================
    // remplacerJournees : remplacement COMPLET
    // ================================================================

    @Test
    @DisplayName("remplacerJournees : efface tout puis réinsère l'état voulu")
    void remplacerJourneesReinsere() {
        Evenement e = evenement("Noel", "noel", true, null);
        when(evenements.findById(e.getId())).thenReturn(Mono.just(e));
        when(journees.deleteByEvenementId(e.getId())).thenReturn(Mono.empty());
        when(journees.saveAll(anyList()))
                .thenAnswer(inv -> Flux.fromIterable((Iterable<JourneeEvenement>) inv.getArgument(0)));
        // Après réinsertion, le détail admin recharge toutes les journées.
        when(journees.findByEvenementIdOrderByOrdreAscJourAsc(e.getId()))
                .thenReturn(Flux.just(journee(e.getId(), true, null, 1)));

        JourneesRequest.JourneeItem item1 = new JourneesRequest.JourneeItem(
                LocalDate.of(2026, 12, 1), null, "Jour 1", null, null, null, null, null, null, null);
        JourneesRequest.JourneeItem item2 = new JourneesRequest.JourneeItem(
                LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 3), "Plage", "d", "https://l",
                UUID.randomUUID(), UUID.randomUUID(), "doc-j", Boolean.FALSE, 9);
        JourneesRequest demande = new JourneesRequest(List.of(item1, item2));

        StepVerifier.create(service.remplacerJournees(e.getId(), demande))
                .assertNext(r -> assertThat(r.journees()).hasSize(1))
                .verifyComplete();

        verify(journees).deleteByEvenementId(e.getId());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<JourneeEvenement>> capt = ArgumentCaptor.forClass(List.class);
        verify(journees).saveAll(capt.capture());
        List<JourneeEvenement> saved = capt.getValue();
        assertThat(saved).hasSize(2);
        // Ordre voulu absent sur item1 → rang dans la liste (0) ; présent sur item2 → 9.
        assertThat(saved.get(0).getOrdre()).isEqualTo(0);
        assertThat(saved.get(0).getActif()).isTrue();
        assertThat(saved.get(1).getOrdre()).isEqualTo(9);
        assertThat(saved.get(1).getActif()).isFalse();
        assertThat(saved.get(1).getImageDocumentId()).isEqualTo("doc-j");
    }

    @Test
    @DisplayName("remplacerJournees : demande nulle → calendrier vidé (saveAll sur liste vide)")
    void remplacerJourneesDemandeNulle() {
        Evenement e = evenement("Noel", "noel", true, null);
        when(evenements.findById(e.getId())).thenReturn(Mono.just(e));
        when(journees.deleteByEvenementId(e.getId())).thenReturn(Mono.empty());
        when(journees.saveAll(anyList())).thenReturn(Flux.empty());
        when(journees.findByEvenementIdOrderByOrdreAscJourAsc(e.getId())).thenReturn(Flux.empty());

        StepVerifier.create(service.remplacerJournees(e.getId(), null))
                .assertNext(r -> assertThat(r.journees()).isEmpty())
                .verifyComplete();

        verify(journees).deleteByEvenementId(e.getId());
    }

    @Test
    @DisplayName("remplacerJournees : id inconnu → 404")
    void remplacerJourneesInconnu() {
        UUID id = UUID.randomUUID();
        when(evenements.findById(id)).thenReturn(Mono.empty());

        StepVerifier.create(service.remplacerJournees(id, new JourneesRequest(List.of())))
                .expectError(ResponseStatusException.class)
                .verify();

        verify(journees, never()).deleteByEvenementId(any());
    }
}
