package com.restart.market_service.service.impl;

import com.restart.market_service.cache.CacheDePortee;
import com.restart.market_service.dto.request.DecisionRequest;
import com.restart.market_service.entities.Avis;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.entities.BoutiqueDocument;
import com.restart.market_service.entities.Produit;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.enums.StatutModeration;
import com.restart.market_service.enums.TypeDocumentBoutique;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.client.ClientDelivery;
import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.metrics.MarketMetrics;
import com.restart.market_service.repository.AvisRepository;
import com.restart.market_service.repository.BoutiqueDocumentRepository;
import com.restart.market_service.repository.BoutiqueRepository;
import com.restart.market_service.repository.ProduitRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Les trois files de moderation.
 *
 * <p>Ce qui est pince ici : le motif obligatoire au refus, les transitions
 * impossibles, l'eviction du cache apres l'ecriture, et le recalcul des
 * agregats quand un avis change d'etat.
 */
@DisplayName("ModerationServiceImpl")
class ModerationServiceImplTest {

    private static final String MODERATEUR = "admin-1";

    private BoutiqueRepository boutiques;
    private BoutiqueDocumentRepository documents;
    private ProduitRepository produits;
    private AvisRepository avis;
    private CacheDePortee cache;
    private NotificateurDeDecision notificateur;
    private ClientMedia media;
    private ModerationServiceImpl service;

    @BeforeEach
    void preparer() {
        boutiques = mock(BoutiqueRepository.class);
        produits = mock(ProduitRepository.class);
        avis = mock(AvisRepository.class);
        cache = mock(CacheDePortee.class);
        when(cache.evincer(anyString())).thenReturn(Mono.empty());
        when(boutiques.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));
        when(produits.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));
        when(avis.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));
        when(produits.reconcilierLesAgregats(any())).thenReturn(Mono.empty());
        // La decision sur un article retrouve le proprietaire par sa boutique :
        // sans ce simulacre, findById rend null et la chaine casse.
        when(boutiques.findById(any(UUID.class)))
                .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
        notificateur = mock(NotificateurDeDecision.class);
        when(notificateur.boutique(any(), any(), any(), any())).thenReturn(Mono.empty());
        when(notificateur.produit(any(), any(), any(), any())).thenReturn(Mono.empty());
        when(notificateur.avis(any(), any(), any())).thenReturn(Mono.empty());
        documents = mock(BoutiqueDocumentRepository.class);
        media = mock(ClientMedia.class);
        var delivery = mock(ClientDelivery.class);
        // Par défaut le compte n'est PAS partenaire logistique : l'approbation de
        // boutique passe le recontrôle bidirectionnel. Un test dédié re-stubbe.
        when(delivery.estPartenaireLogistique(anyString())).thenReturn(Mono.just(false));
        var produitService = mock(com.restart.market_service.service.IProduitService.class);
        var audit = mock(com.restart.market_service.client.ClientAudit.class);
        when(audit.consignerModeration(any(), any(), any(), any())).thenReturn(Mono.empty());
        service = new ModerationServiceImpl(boutiques, documents, produits, avis, cache,
                new MarketMetrics(new SimpleMeterRegistry()), notificateur, media, delivery,
                produitService, audit);
    }

    private static Boutique boutique(StatutBoutique statut) {
        Boutique boutique = new Boutique();
        boutique.setId(UUID.randomUUID());
        boutique.setAuthUserId("vendeur-1");
        boutique.setStatut(statut);
        return boutique;
    }

    private static Produit produit() {
        Produit produit = new Produit();
        produit.setId(UUID.randomUUID());
        produit.setNom("Bazin riche");
        // La boutique, sans quoi la notification ne retrouve pas le vendeur.
        produit.setBoutiqueId(UUID.randomUUID());
        produit.setStatutModeration(StatutModeration.EN_ATTENTE);
        return produit;
    }

    private static Avis unAvis() {
        Avis avis = new Avis();
        avis.setId(UUID.randomUUID());
        avis.setProduitId(UUID.randomUUID());
        avis.setAuthUserId("client-1");
        avis.setNote((short) 4);
        avis.setStatutModeration(StatutModeration.EN_ATTENTE);
        return avis;
    }

    // ==================================================================
    @Nested
    @DisplayName("Le motif")
    class Motif {

        /**
         * Verifie dans le SERVICE et non par une annotation.
         *
         * <p>La regle depend du SENS de la decision : {@code @NotBlank} sur le
         * champ refuserait aussi les approbations, qui n'ont rien a expliquer.
         */
        @ParameterizedTest(name = "{0}")
        @EnumSource(value = DecisionRequest.Sens.class, names = {"REJETER", "SUSPENDRE"})
        @DisplayName("est obligatoire au refus et a la suspension")
        void obligatoireAuRefus(DecisionRequest.Sens sens) {
            assertThatThrownBy(() -> service.deciderBoutique(MODERATEUR, UUID.randomUUID(),
                    new DecisionRequest(sens, "  ")))
                    .isInstanceOf(RefusExplique.class)
                    .hasMessageContaining("doit porter un motif");
        }

        @Test
        @DisplayName("est facultatif a l'approbation")
        void facultatifALApprobation() {
            Boutique b = boutique(StatutBoutique.EN_ATTENTE);
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));

            StepVerifier.create(service.deciderBoutique(MODERATEUR, b.getId(),
                            new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)))
                    .assertNext(r -> assertThat(r.statut())
                            .isEqualTo(StatutBoutique.APPROUVEE))
                    .verifyComplete();
        }

        @Test
        @DisplayName("est RENDU au vendeur")
        void motifRendu() {
            Boutique b = boutique(StatutBoutique.EN_ATTENTE);
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));

            StepVerifier.create(service.deciderBoutique(MODERATEUR, b.getId(),
                            new DecisionRequest(DecisionRequest.Sens.REJETER,
                                    "RCCM illisible")))
                    .assertNext(r -> assertThat(r.motifDecision())
                            .withFailMessage("""
                                    Le motif n'est pas rendu au vendeur.

                                    Un refus dont on ignore la cause se represente a \
                                    l'identique, et fait deux fois le travail de \
                                    l'equipe de moderation.""")
                            .isEqualTo("RCCM illisible"))
                    .verifyComplete();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les boutiques")
    class Boutiques {

        /**
         * L'eviction suit l'ECRITURE, jamais l'inverse.
         *
         * <p>Evincer d'abord laisserait une fenetre ou une requete concurrente
         * recalculerait l'ancienne portee et la remettrait en cache.
         */
        @Test
        @DisplayName("approuver evince la portee du vendeur")
        void approbationEvince() {
            Boutique b = boutique(StatutBoutique.EN_ATTENTE);
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));

            service.deciderBoutique(MODERATEUR, b.getId(),
                    new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)).block();

            verify(boutiques).save(any());
            verify(cache).evincer("vendeur-1");
        }

        @Test
        @DisplayName("inscrit QUI a decide : une decision anonyme ne se discute pas")
        void tracabilite() {
            Boutique b = boutique(StatutBoutique.EN_ATTENTE);
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));

            service.deciderBoutique(MODERATEUR, b.getId(),
                    new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)).block();

            assertThat(b.getDecidePar()).isEqualTo(MODERATEUR);
            assertThat(b.getDecideLe()).isNotNull();
        }

        /**
         * Suspendre suppose une boutique DEJA approuvee.
         *
         * <p>Suspendre un dossier en attente n'a pas de sens : il n'a jamais
         * rien publie, et l'etat resultant serait indistinguable d'un refus.
         */
        @Test
        @DisplayName("ne suspend QUE ce qui est approuve")
        void suspensionBornee() {
            Boutique b = boutique(StatutBoutique.EN_ATTENTE);
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));

            StepVerifier.create(service.deciderBoutique(MODERATEUR, b.getId(),
                            new DecisionRequest(DecisionRequest.Sens.SUSPENDRE, "fraude")))
                    .expectErrorSatisfies(e -> assertThat(e)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("Seule une boutique approuvee"))
                    .verify();
        }

        @Test
        @DisplayName("une boutique inconnue est introuvable")
        void inconnue() {
            UUID id = UUID.randomUUID();
            when(boutiques.findById(id)).thenReturn(Mono.empty());

            StepVerifier.create(service.deciderBoutique(MODERATEUR, id,
                            new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)))
                    .expectError(MarketException.class)
                    .verify();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le vendeur est prevenu")
    class Notification {

        /**
         * Sans cela, le vendeur devait revenir voir.
         *
         * <p>Pour un refus, il attendait une reponse deja arrivee — puis
         * redeposait le meme dossier.
         */
        @Test
        @DisplayName("une decision sur une boutique part au vendeur, avec son motif")
        void boutiquePrevenue() {
            Boutique b = boutique(StatutBoutique.EN_ATTENTE);
            b.setNom("Sankadi Textile");
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));

            service.deciderBoutique(MODERATEUR, b.getId(),
                    new DecisionRequest(DecisionRequest.Sens.REJETER, "RCCM illisible"))
                    .block();

            verify(notificateur).boutique("vendeur-1", "Sankadi Textile",
                    NotificateurDeDecision.Sens.REJETE, "RCCM illisible");
        }

        @Test
        @DisplayName("une decision sur un article part au PROPRIETAIRE de sa boutique")
        void articlePrevenu() {
            Produit p = produit();
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));

            service.deciderProduit(MODERATEUR, p.getId(),
                    new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)).block();

            verify(notificateur).produit("vendeur-1", "Bazin riche",
                    NotificateurDeDecision.Sens.APPROUVE, null);
        }

        /**
         * Les deux enumerations de sens ne doivent pas diverger.
         *
         * <p>{@code DecisionRequest.Sens} decrit ce qu'un moderateur DEMANDE ;
         * {@code NotificateurDeDecision.Sens} porte ce qu'on ECRIT a quelqu'un.
         * Une correspondance fausse enverrait « approuvee » a un vendeur dont
         * la boutique vient d'etre suspendue.
         */
        @Test
        @DisplayName("une suspension est annoncee comme une suspension")
        void suspensionAnnoncee() {
            Boutique b = boutique(StatutBoutique.APPROUVEE);
            b.setNom("Sankadi");
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));

            service.deciderBoutique(MODERATEUR, b.getId(),
                    new DecisionRequest(DecisionRequest.Sens.SUSPENDRE, "verification"))
                    .block();

            verify(notificateur).boutique("vendeur-1", "Sankadi",
                    NotificateurDeDecision.Sens.SUSPENDU, "verification");
        }

        /**
         * UNE NOTIFICATION NE FAIT JAMAIS ECHOUER UNE DECISION.
         *
         * <p>La decision est deja ecrite quand le notificateur est appele.
         * Propager son erreur annulerait une moderation parce qu'un courriel
         * n'est pas parti — et le moderateur, voyant l'echec, la rendrait deux
         * fois.
         */
        @Test
        @DisplayName("une notification en panne n'annule pas la decision")
        void notificationEnPanne() {
            Boutique b = boutique(StatutBoutique.EN_ATTENTE);
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));
            when(notificateur.boutique(any(), any(), any(), any()))
                    .thenReturn(Mono.error(new IllegalStateException("notification HS")));

            StepVerifier.create(service.deciderBoutique(MODERATEUR, b.getId(),
                            new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)))
                    .assertNext(reponse -> assertThat(reponse.statut())
                            .withFailMessage("""
                                    Une notification en panne fait echouer la decision.

                                    Elle est deja ecrite en base : le moderateur \
                                    verrait un echec, reprendrait sa decision, et la \
                                    file afficherait un element qui n'y est plus.""")
                            .isEqualTo(StatutBoutique.APPROUVEE))
                    .verifyComplete();

            verify(boutiques).save(any());
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les articles et les avis")
    class ArticlesEtAvis {

        @Test
        @DisplayName("un article ne se SUSPEND pas : il se rejette")
        void articleNonSuspendable() {
            assertThatThrownBy(() -> service.deciderProduit(MODERATEUR, UUID.randomUUID(),
                    new DecisionRequest(DecisionRequest.Sens.SUSPENDRE, "motif")))
                    .isInstanceOf(RefusExplique.class)
                    .hasMessageContaining("ne se suspend pas");
        }

        @Test
        @DisplayName("un avis non plus")
        void avisNonSuspendable() {
            assertThatThrownBy(() -> service.deciderAvis(MODERATEUR, UUID.randomUUID(),
                    new DecisionRequest(DecisionRequest.Sens.SUSPENDRE, "motif")))
                    .isInstanceOf(RefusExplique.class);
        }

        @Test
        @DisplayName("approuver un article le rend publiable")
        void approbationDArticle() {
            Produit p = produit();
            when(produits.findById(p.getId())).thenReturn(Mono.just(p));

            StepVerifier.create(service.deciderProduit(MODERATEUR, p.getId(),
                            new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)))
                    .assertNext(r -> assertThat(r.statutModeration())
                            .isEqualTo(StatutModeration.APPROUVE))
                    .verifyComplete();
        }

        /**
         * La note moyenne change avec l'etat d'un avis.
         *
         * <p>Recalculee et non incrementee : un increment suppose connaitre
         * l'etat precedent, et se desynchronise des qu'une decision est reprise.
         */
        @ParameterizedTest(name = "{0}")
        @EnumSource(value = DecisionRequest.Sens.class, names = {"APPROUVER", "REJETER"})
        @DisplayName("toute decision sur un avis recalcule les agregats")
        void agregatsRecalcules(DecisionRequest.Sens sens) {
            Avis a = unAvis();
            when(avis.findById(a.getId())).thenReturn(Mono.just(a));

            service.deciderAvis(MODERATEUR, a.getId(),
                    new DecisionRequest(sens, "motif")).block();

            verify(produits).reconcilierLesAgregats(a.getProduitId());
        }

        /**
         * Le libelle d'auteur ne doit pas etre l'identifiant.
         *
         * <p>Il relierait chaque avis au compte qui l'a ecrit, sur une page
         * publique.
         */
        @Test
        @DisplayName("un avis rendu ne porte pas l'identifiant de son auteur")
        void auteurAnonymise() {
            Avis a = unAvis();
            when(avis.findById(a.getId())).thenReturn(Mono.just(a));

            StepVerifier.create(service.deciderAvis(MODERATEUR, a.getId(),
                            new DecisionRequest(DecisionRequest.Sens.APPROUVER, null)))
                    .assertNext(r -> assertThat(r.auteur())
                            .isNotEqualTo("client-1")
                            .contains("…"))
                    .verifyComplete();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Administration des boutiques")
    class Administration {

        @Test
        @DisplayName("la liste admin traduit le statut en nom d'enum et delegue")
        void listeAdmin() {
            when(boutiques.pourAdmin(any(), any(), anyBoolean(), anyInt(), anyInt()))
                    .thenReturn(Flux.just(boutique(StatutBoutique.SUSPENDUE)));

            StepVerifier.create(service.boutiquesPourAdmin(StatutBoutique.SUSPENDUE, null, true, 0, 20))
                    .assertNext(r -> assertThat(r.statut()).isEqualTo(StatutBoutique.SUSPENDUE))
                    .verifyComplete();

            // statut -> nom d'enum ; q nul -> motif nul ; recent transmis ; taille/decalage calcules.
            verify(boutiques).pourAdmin(eq("SUSPENDUE"), isNull(), eq(true), eq(20), eq(0));
        }

        @Test
        @DisplayName("les documents portent leur lien signe, nul si non signable")
        void documents() {
            UUID bid = UUID.randomUUID();
            when(documents.findByBoutiqueId(bid)).thenReturn(Flux.just(
                    piece(TypeDocumentBoutique.RCCM, "doc-rccm"),
                    piece(TypeDocumentBoutique.NIF, "doc-nif")));
            // media ne signe que RCCM : l'entree NIF manque de la carte.
            when(media.liensSignes(anyList()))
                    .thenReturn(Mono.just(Map.of("doc-rccm", "https://media/signe/rccm")));

            StepVerifier.create(service.documentsDeLaBoutique(bid).collectList())
                    .assertNext(docs -> {
                        assertThat(docs).hasSize(2);
                        assertThat(docs.get(0).url()).isEqualTo("https://media/signe/rccm");
                        // Non signable -> url nulle, mais la piece reste listee.
                        assertThat(docs.get(1).url()).isNull();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("supprimer efface la boutique puis evince la portee du proprietaire")
        void suppression() {
            Boutique b = boutique(StatutBoutique.APPROUVEE);
            when(boutiques.findById(b.getId())).thenReturn(Mono.just(b));
            when(boutiques.deleteById(b.getId())).thenReturn(Mono.empty());

            StepVerifier.create(service.supprimerBoutique(MODERATEUR, b.getId())).verifyComplete();

            verify(boutiques).deleteById(b.getId());
            verify(cache).evincer("vendeur-1");
        }

        @Test
        @DisplayName("supprimer une boutique inexistante rend une erreur")
        void suppressionIntrouvable() {
            UUID bid = UUID.randomUUID();
            when(boutiques.findById(bid)).thenReturn(Mono.empty());

            StepVerifier.create(service.supprimerBoutique(MODERATEUR, bid)).verifyError();
        }

        private BoutiqueDocument piece(TypeDocumentBoutique type, String documentId) {
            BoutiqueDocument d = new BoutiqueDocument();
            d.setBoutiqueId(UUID.randomUUID());
            d.setType(type);
            d.setDocumentId(documentId);
            return d;
        }
    }
}
