package com.restart.market_service.web;

import com.restart.market_service.dto.request.CorrectionAvisRequest;
import com.restart.market_service.dto.request.CorrectionProduitRequest;
import com.restart.market_service.dto.request.DecisionRequest;
import com.restart.market_service.dto.response.DocumentBoutiqueResponse;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.enums.StatutModeration;
import com.restart.market_service.enums.TypeDocumentBoutique;
import com.restart.market_service.service.ICategorieService;
import com.restart.market_service.service.IModerationService;
import com.restart.market_service.service.IProduitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le contrôleur d'administration : modération et arbre du catalogue.
 *
 * <p>Monté SANS serveur ni sécurité : on appelle les méthodes directement, avec
 * un {@link Jwt} construit à la main. On vérifie ce que le contrôleur AJOUTE à
 * la délégation : le sujet du jeton transmis comme modérateur (traçabilité), la
 * normalisation du tri (`recent` sauf `ancien`), et le passage des paramètres de
 * pagination par le composant {@link Pagination} réel.
 */
@DisplayName("AdminMarketController")
class AdminMarketControllerTest {

    private static final String MODERATEUR = "admin-7";

    private IModerationService moderation;
    private IProduitService produits;
    private ICategorieService categories;
    private AdminMarketController controller;

    private static Jwt jeton(String sujet) {
        return Jwt.withTokenValue("jeton").header("alg", "none").subject(sujet).build();
    }

    @BeforeEach
    void preparer() {
        moderation = mock(IModerationService.class);
        produits = mock(IProduitService.class);
        categories = mock(ICategorieService.class);
        controller = new AdminMarketController(moderation, produits, categories,
                new Pagination(100, 20));
    }

    // ------------------------------------------------------------- boutiques

    @Test
    @DisplayName("boutiques : tri par défaut = recent, pagination résolue")
    void boutiquesRecentParDefaut() {
        when(moderation.boutiquesPourAdmin(any(), any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(Flux.empty());

        StepVerifier.create(controller.boutiques(StatutBoutique.EN_ATTENTE, "sankadi",
                "recent", null, null)).verifyComplete();

        // q transmis, recent=true, page null -> 0, taille null -> 20 (defaut).
        verify(moderation).boutiquesPourAdmin(eq(StatutBoutique.EN_ATTENTE), eq("sankadi"),
                eq(true), eq(0), eq(20));
    }

    @Test
    @DisplayName("boutiques : tri=ancien inverse l'ordre (recent=false)")
    void boutiquesTriAncien() {
        when(moderation.boutiquesPourAdmin(any(), any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(Flux.empty());

        controller.boutiques(null, null, "ancien", 2, 50).blockLast();

        verify(moderation).boutiquesPourAdmin(isNull(), isNull(), eq(false), eq(2), eq(50));
    }

    @Test
    @DisplayName("documents : délègue sur l'identifiant de boutique")
    void documents() {
        UUID bid = UUID.randomUUID();
        DocumentBoutiqueResponse doc = new DocumentBoutiqueResponse(
                TypeDocumentBoutique.RCCM, "doc-1", "https://media/signe");
        when(moderation.documentsDeLaBoutique(bid)).thenReturn(Flux.just(doc));

        StepVerifier.create(controller.documentsBoutique(bid))
                .assertNext(d -> assertThat(d.documentId()).isEqualTo("doc-1"))
                .verifyComplete();
        verify(moderation).documentsDeLaBoutique(bid);
    }

    @Test
    @DisplayName("décider une boutique inscrit le sujet du jeton comme modérateur")
    void deciderBoutique() {
        UUID bid = UUID.randomUUID();
        DecisionRequest decision = new DecisionRequest(DecisionRequest.Sens.REJETER, "RCCM illisible");
        when(moderation.deciderBoutique(eq(MODERATEUR), eq(bid), eq(decision)))
                .thenReturn(Mono.empty());

        StepVerifier.create(controller.deciderBoutique(jeton(MODERATEUR), bid, decision))
                .verifyComplete();
        verify(moderation).deciderBoutique(MODERATEUR, bid, decision);
    }

    @Test
    @DisplayName("supprimer une boutique passe le sujet du jeton")
    void supprimerBoutique() {
        UUID bid = UUID.randomUUID();
        when(moderation.supprimerBoutique(MODERATEUR, bid)).thenReturn(Mono.empty());

        StepVerifier.create(controller.supprimerBoutique(jeton(MODERATEUR), bid)).verifyComplete();
        verify(moderation).supprimerBoutique(MODERATEUR, bid);
    }

    // -------------------------------------------------------------- articles

    @Test
    @DisplayName("produits : file d'attente, tri par défaut")
    void produitsFileAttente() {
        when(moderation.produitsAModerer(anyBoolean(), anyInt(), anyInt())).thenReturn(Flux.empty());

        controller.produits("recent", null, null).blockLast();

        verify(moderation).produitsAModerer(eq(true), eq(0), eq(20));
    }

    @Test
    @DisplayName("produits filtrés : statut/boutique/recherche transmis, tri=ancien")
    void produitsFiltres() {
        UUID boutique = UUID.randomUUID();
        when(moderation.produitsPourAdmin(any(), any(), any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(Flux.empty());

        controller.produitsFiltres(StatutModeration.REJETE, "bazin", boutique, "ancien", 1, 10)
                .blockLast();

        verify(moderation).produitsPourAdmin(eq(StatutModeration.REJETE), eq("bazin"),
                eq(boutique), eq(false), eq(1), eq(10));
    }

    @Test
    @DisplayName("décider un article passe le sujet du jeton")
    void deciderProduit() {
        UUID pid = UUID.randomUUID();
        DecisionRequest decision = new DecisionRequest(DecisionRequest.Sens.APPROUVER, null);
        when(moderation.deciderProduit(MODERATEUR, pid, decision)).thenReturn(Mono.empty());

        StepVerifier.create(controller.deciderProduit(jeton(MODERATEUR), pid, decision))
                .verifyComplete();
        verify(moderation).deciderProduit(MODERATEUR, pid, decision);
    }

    @Test
    @DisplayName("corriger un article délègue au service produit (pas de décision)")
    void corrigerProduit() {
        UUID pid = UUID.randomUUID();
        // Corps transmis tel quel : le contrôleur ne l'inspecte pas.
        CorrectionProduitRequest correction = null;
        when(produits.corrigerProduit(pid, correction)).thenReturn(Mono.empty());

        StepVerifier.create(controller.corrigerProduit(pid, correction)).verifyComplete();
        verify(produits).corrigerProduit(pid, correction);
    }

    @Test
    @DisplayName("supprimer un article passe le sujet du jeton")
    void supprimerProduit() {
        UUID pid = UUID.randomUUID();
        when(moderation.supprimerProduit(MODERATEUR, pid)).thenReturn(Mono.empty());

        StepVerifier.create(controller.supprimerProduit(jeton(MODERATEUR), pid)).verifyComplete();
        verify(moderation).supprimerProduit(MODERATEUR, pid);
    }

    // ------------------------------------------------------------------ avis

    @Test
    @DisplayName("avis : file d'attente, tri par défaut")
    void avisFileAttente() {
        when(moderation.avisAModerer(anyBoolean(), anyInt(), anyInt())).thenReturn(Flux.empty());

        controller.avis("recent", null, null).blockLast();

        verify(moderation).avisAModerer(eq(true), eq(0), eq(20));
    }

    @Test
    @DisplayName("avis filtrés : statut transmis, tri=ancien")
    void avisFiltres() {
        when(moderation.avisPourAdmin(any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(Flux.empty());

        controller.avisFiltres(StatutModeration.APPROUVE, "ancien", 0, 5).blockLast();

        verify(moderation).avisPourAdmin(eq(StatutModeration.APPROUVE), eq(false), eq(0), eq(5));
    }

    @Test
    @DisplayName("corriger un avis extrait le commentaire du corps")
    void corrigerAvis() {
        UUID aid = UUID.randomUUID();
        when(moderation.corrigerAvis(aid, "texte corrige")).thenReturn(Mono.empty());

        StepVerifier.create(controller.corrigerAvis(aid,
                new CorrectionAvisRequest("texte corrige"))).verifyComplete();
        verify(moderation).corrigerAvis(aid, "texte corrige");
    }

    @Test
    @DisplayName("décider un avis passe le sujet du jeton")
    void deciderAvis() {
        UUID aid = UUID.randomUUID();
        DecisionRequest decision = new DecisionRequest(DecisionRequest.Sens.REJETER, "hors sujet");
        when(moderation.deciderAvis(MODERATEUR, aid, decision)).thenReturn(Mono.empty());

        StepVerifier.create(controller.deciderAvis(jeton(MODERATEUR), aid, decision))
                .verifyComplete();
        verify(moderation).deciderAvis(MODERATEUR, aid, decision);
    }

    // ------------------------------------------------------------ catégories

    @Test
    @DisplayName("créer une catégorie transmet tous les paramètres")
    void creerCategorie() {
        UUID parent = UUID.randomUUID();
        when(categories.creer("Textile", parent, 3, "ico", "#fff", "img-1"))
                .thenReturn(Mono.empty());

        StepVerifier.create(controller.creerCategorie("Textile", parent, 3, "ico", "#fff", "img-1"))
                .verifyComplete();
        verify(categories).creer("Textile", parent, 3, "ico", "#fff", "img-1");
    }

    @Test
    @DisplayName("modifier une catégorie transmet tous les paramètres")
    void modifierCategorie() {
        UUID cid = UUID.randomUUID();
        when(categories.renommer(cid, "Neuf", 1, Boolean.FALSE, "ic", "#000", "img"))
                .thenReturn(Mono.empty());

        StepVerifier.create(controller.modifierCategorie(cid, "Neuf", 1, Boolean.FALSE,
                "ic", "#000", "img")).verifyComplete();
        verify(categories).renommer(cid, "Neuf", 1, Boolean.FALSE, "ic", "#000", "img");
    }

    @Test
    @DisplayName("supprimer une catégorie délègue")
    void supprimerCategorie() {
        UUID cid = UUID.randomUUID();
        when(categories.supprimer(cid)).thenReturn(Mono.empty());

        StepVerifier.create(controller.supprimerCategorie(cid)).verifyComplete();
        verify(categories).supprimer(cid);
    }
}
