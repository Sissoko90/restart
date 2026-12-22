package com.restart.market_service.web;

import com.restart.market_service.dto.request.AjustementStockRequest;
import com.restart.market_service.dto.request.CreationBoutiqueRequest;
import com.restart.market_service.dto.request.CreationProduitRequest;
import com.restart.market_service.dto.request.GalerieBoutiqueRequest;
import com.restart.market_service.dto.request.ImagesBoutiqueRequest;
import com.restart.market_service.dto.request.PieceJustificativeRequest;
import com.restart.market_service.dto.request.VitrineBoutiqueRequest;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.MouvementStockResponse;
import com.restart.market_service.dto.response.PageResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.dto.response.StockLigneResponse;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.service.IBoutiqueService;
import com.restart.market_service.service.IProduitService;
import com.restart.market_service.service.StatistiquesBoutiqueService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'espace boutique du vendeur.
 *
 * <p>Monté sans serveur ni sécurité : méthodes appelées directement avec un
 * {@link Jwt} construit à la main. On vérifie surtout ce que le contrôleur
 * CALCULE lui-même : le repli 204 de {@code /moi} quand il n'y a pas de boutique
 * (et le passage des VRAIES erreurs), les bornes de la fenêtre de statistiques
 * (1..365) et du pourcentage de promotion (0..90), le reste étant une
 * délégation sur le sujet du jeton.
 */
@DisplayName("BoutiqueController")
class BoutiqueControllerTest {

    private static final String VENDEUR = "vendeur-9";

    private IBoutiqueService boutiques;
    private IProduitService produits;
    private StatistiquesBoutiqueService statistiques;
    private BoutiqueController controller;

    private static Jwt jeton(String sujet) {
        return Jwt.withTokenValue("jeton").header("alg", "none").subject(sujet).build();
    }

    @BeforeEach
    void preparer() {
        boutiques = mock(IBoutiqueService.class);
        produits = mock(IProduitService.class);
        statistiques = mock(StatistiquesBoutiqueService.class);
        controller = new BoutiqueController(boutiques, produits, new Pagination(100, 20),
                statistiques);
    }

    // ---------------------------------------------------------------- dossier

    @Test
    @DisplayName("ouvrir délègue avec le sujet du jeton")
    void ouvrir() {
        CreationBoutiqueRequest demande = null;
        BoutiqueResponse rendu = boutique(UUID.randomUUID());
        when(boutiques.ouvrir(VENDEUR, demande)).thenReturn(Mono.just(rendu));

        StepVerifier.create(controller.ouvrir(jeton(VENDEUR), demande))
                .expectNext(rendu).verifyComplete();
        verify(boutiques).ouvrir(VENDEUR, demande);
    }

    @Test
    @DisplayName("ma boutique existante : 200 avec le corps")
    void mienneOk() {
        BoutiqueResponse rendu = boutique(UUID.randomUUID());
        when(boutiques.mienne(VENDEUR)).thenReturn(Mono.just(rendu));

        StepVerifier.create(controller.mienne(jeton(VENDEUR)))
                .assertNext(reponse -> {
                    assertThat(reponse.getStatusCode()).isEqualTo(HttpStatus.OK);
                    assertThat(reponse.getBody()).isEqualTo(rendu);
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("aucune boutique (NOT_FOUND) : 204 et non une erreur")
    void mienneAbsente() {
        when(boutiques.mienne(VENDEUR)).thenReturn(Mono.error(MarketException.introuvable()));

        StepVerifier.create(controller.mienne(jeton(VENDEUR)))
                .assertNext(reponse -> {
                    assertThat(reponse.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
                    assertThat(reponse.getBody()).isNull();
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("une VRAIE erreur (503) garde son statut, pas transformée en 204")
    void mienneErreurReelle() {
        when(boutiques.mienne(VENDEUR))
                .thenReturn(Mono.error(MarketException.dependanceIndisponible("user-service")));

        StepVerifier.create(controller.mienne(jeton(VENDEUR)))
                .expectErrorSatisfies(e -> assertThat(e)
                        .isInstanceOf(MarketException.class)
                        .satisfies(ex -> assertThat(((MarketException) ex).getStatusCode().value())
                                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value())))
                .verify();
    }

    @Test
    @DisplayName("stats : la fenêtre par défaut (30) est transmise telle quelle")
    void statsFenetreNormale() {
        when(statistiques.pourLeVendeur(VENDEUR, 30)).thenReturn(Mono.empty());

        StepVerifier.create(controller.statistiques(jeton(VENDEUR), 30)).verifyComplete();
        verify(statistiques).pourLeVendeur(VENDEUR, 30);
    }

    @Test
    @DisplayName("stats : une fenêtre < 1 est ramenée à 1")
    void statsFenetrePlancher() {
        when(statistiques.pourLeVendeur(eq(VENDEUR), anyInt())).thenReturn(Mono.empty());

        controller.statistiques(jeton(VENDEUR), 0).block();

        verify(statistiques).pourLeVendeur(VENDEUR, 1);
    }

    @Test
    @DisplayName("stats : une fenêtre > 365 est plafonnée à 365")
    void statsFenetrePlafond() {
        when(statistiques.pourLeVendeur(eq(VENDEUR), anyInt())).thenReturn(Mono.empty());

        controller.statistiques(jeton(VENDEUR), 10_000).block();

        verify(statistiques).pourLeVendeur(VENDEUR, 365);
    }

    @Test
    @DisplayName("modifier délègue avec le sujet du jeton")
    void modifier() {
        CreationBoutiqueRequest demande = null;
        when(boutiques.modifier(VENDEUR, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.modifier(jeton(VENDEUR), demande)).verifyComplete();
        verify(boutiques).modifier(VENDEUR, demande);
    }

    @Test
    @DisplayName("images délègue")
    void images() {
        ImagesBoutiqueRequest demande = null;
        when(boutiques.mettreAJourImages(VENDEUR, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.images(jeton(VENDEUR), demande)).verifyComplete();
        verify(boutiques).mettreAJourImages(VENDEUR, demande);
    }

    @Test
    @DisplayName("vitrine (moi) délègue")
    void vitrineMoi() {
        VitrineBoutiqueRequest demande = null;
        when(boutiques.mettreAJourVitrine(VENDEUR, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.vitrineMoi(jeton(VENDEUR), demande)).verifyComplete();
        verify(boutiques).mettreAJourVitrine(VENDEUR, demande);
    }

    @Test
    @DisplayName("galerie (moi) délègue")
    void galerieMoi() {
        GalerieBoutiqueRequest demande = null;
        when(boutiques.mettreAJourGalerie(VENDEUR, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.galerieMoi(jeton(VENDEUR), demande)).verifyComplete();
        verify(boutiques).mettreAJourGalerie(VENDEUR, demande);
    }

    @Test
    @DisplayName("rattacher une pièce délègue")
    void rattacher() {
        PieceJustificativeRequest demande = null;
        when(boutiques.rattacherUnePiece(VENDEUR, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.rattacher(jeton(VENDEUR), demande)).verifyComplete();
        verify(boutiques).rattacherUnePiece(VENDEUR, demande);
    }

    @Test
    @DisplayName("vitrine publique : la SEULE méthode qui prend un identifiant")
    void vitrine() {
        UUID bid = UUID.randomUUID();
        BoutiqueResponse rendu = boutique(bid);
        when(boutiques.vitrine(bid)).thenReturn(Mono.just(rendu));

        StepVerifier.create(controller.vitrine(bid)).expectNext(rendu).verifyComplete();
        verify(boutiques).vitrine(bid);
    }

    @Test
    @DisplayName("liste publique des boutiques : pagination résolue")
    void lesBoutiques() {
        PageResponse<BoutiqueResponse> page = PageResponse.de(List.of(), 0, 0, 20);
        when(boutiques.lesBoutiques(0, 20)).thenReturn(Mono.just(page));

        StepVerifier.create(controller.lesBoutiques(null, null)).expectNext(page).verifyComplete();
        verify(boutiques).lesBoutiques(0, 20);
    }

    // --------------------------------------------------------------- articles

    @Test
    @DisplayName("mes articles : pagination résolue, sujet du jeton")
    void mesProduits() {
        PageResponse<ProduitResponse> page = PageResponse.de(List.of(), 0, 0, 20);
        when(produits.mesProduits(VENDEUR, 0, 20)).thenReturn(Mono.just(page));

        StepVerifier.create(controller.mesProduits(jeton(VENDEUR), null, null))
                .expectNext(page).verifyComplete();
        verify(produits).mesProduits(VENDEUR, 0, 20);
    }

    @Test
    @DisplayName("créer un article délègue avec le sujet du jeton")
    void creer() {
        CreationProduitRequest demande = null;
        when(produits.creer(VENDEUR, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.creer(jeton(VENDEUR), demande)).verifyComplete();
        verify(produits).creer(VENDEUR, demande);
    }

    @Test
    @DisplayName("modifier un article délègue")
    void modifierProduit() {
        UUID pid = UUID.randomUUID();
        CreationProduitRequest demande = null;
        when(produits.modifier(VENDEUR, pid, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.modifierProduit(jeton(VENDEUR), pid, demande)).verifyComplete();
        verify(produits).modifier(VENDEUR, pid, demande);
    }

    @Test
    @DisplayName("photos délègue la liste")
    void photos() {
        UUID pid = UUID.randomUUID();
        when(produits.remplacerLesPhotos(eq(VENDEUR), eq(pid), any())).thenReturn(Mono.empty());

        StepVerifier.create(controller.photos(jeton(VENDEUR), pid, List.of())).verifyComplete();
        verify(produits).remplacerLesPhotos(eq(VENDEUR), eq(pid), any());
    }

    @Test
    @DisplayName("variantes délègue la liste")
    void variantes() {
        UUID pid = UUID.randomUUID();
        when(produits.remplacerLesVariantes(eq(VENDEUR), eq(pid), any())).thenReturn(Mono.empty());

        StepVerifier.create(controller.variantes(jeton(VENDEUR), pid, List.of())).verifyComplete();
        verify(produits).remplacerLesVariantes(eq(VENDEUR), eq(pid), any());
    }

    @Test
    @DisplayName("caractéristiques délègue la liste")
    void caracteristiques() {
        UUID pid = UUID.randomUUID();
        when(produits.remplacerLesCaracteristiques(eq(VENDEUR), eq(pid), any()))
                .thenReturn(Mono.empty());

        StepVerifier.create(controller.caracteristiques(jeton(VENDEUR), pid, List.of()))
                .verifyComplete();
        verify(produits).remplacerLesCaracteristiques(eq(VENDEUR), eq(pid), any());
    }

    @Test
    @DisplayName("points-clés délègue la liste")
    void pointsCles() {
        UUID pid = UUID.randomUUID();
        when(produits.remplacerLesPointsCles(eq(VENDEUR), eq(pid), any())).thenReturn(Mono.empty());

        StepVerifier.create(controller.pointsCles(jeton(VENDEUR), pid, List.of())).verifyComplete();
        verify(produits).remplacerLesPointsCles(eq(VENDEUR), eq(pid), any());
    }

    @Test
    @DisplayName("activation d'un article transmet le drapeau")
    void activation() {
        UUID pid = UUID.randomUUID();
        when(produits.changerLActivation(VENDEUR, pid, false)).thenReturn(Mono.empty());

        StepVerifier.create(controller.activation(jeton(VENDEUR), pid, false)).verifyComplete();
        verify(produits).changerLActivation(VENDEUR, pid, false);
    }

    @Test
    @DisplayName("promotion : un pourcentage plausible passe tel quel")
    void promotionNormale() {
        UUID pid = UUID.randomUUID();
        when(produits.definirPromotion(eq(VENDEUR), eq(pid), anyInt())).thenReturn(Mono.empty());

        controller.promotion(jeton(VENDEUR), pid, 25).block();

        verify(produits).definirPromotion(VENDEUR, pid, 25);
    }

    @Test
    @DisplayName("promotion : un pourcentage négatif est ramené à 0 (retrait)")
    void promotionPlancher() {
        UUID pid = UUID.randomUUID();
        when(produits.definirPromotion(eq(VENDEUR), eq(pid), anyInt())).thenReturn(Mono.empty());

        controller.promotion(jeton(VENDEUR), pid, -5).block();

        verify(produits).definirPromotion(VENDEUR, pid, 0);
    }

    @Test
    @DisplayName("promotion : au-delà de 90 % est plafonnée à 90")
    void promotionPlafond() {
        UUID pid = UUID.randomUUID();
        when(produits.definirPromotion(eq(VENDEUR), eq(pid), anyInt())).thenReturn(Mono.empty());

        controller.promotion(jeton(VENDEUR), pid, 200).block();

        verify(produits).definirPromotion(VENDEUR, pid, 90);
    }

    // ----------------------------------------------------------------- stock

    @Test
    @DisplayName("ajuster le stock délègue les deux identifiants et le corps")
    void ajusterStock() {
        UUID pid = UUID.randomUUID();
        UUID vid = UUID.randomUUID();
        AjustementStockRequest demande = null;
        when(produits.ajusterStock(VENDEUR, pid, vid, demande)).thenReturn(Mono.empty());

        StepVerifier.create(controller.ajusterStock(jeton(VENDEUR), pid, vid, demande))
                .verifyComplete();
        verify(produits).ajusterStock(VENDEUR, pid, vid, demande);
    }

    @Test
    @DisplayName("activation d'une déclinaison transmet le drapeau")
    void activationVariante() {
        UUID pid = UUID.randomUUID();
        UUID vid = UUID.randomUUID();
        when(produits.changerActivationVariante(VENDEUR, pid, vid, true)).thenReturn(Mono.empty());

        StepVerifier.create(controller.activationVariante(jeton(VENDEUR), pid, vid, true))
                .verifyComplete();
        verify(produits).changerActivationVariante(VENDEUR, pid, vid, true);
    }

    @Test
    @DisplayName("mouvements : pagination résolue")
    void mouvements() {
        UUID pid = UUID.randomUUID();
        UUID vid = UUID.randomUUID();
        PageResponse<MouvementStockResponse> page = PageResponse.de(List.of(), 0, 0, 20);
        when(produits.mouvements(VENDEUR, pid, vid, 0, 20)).thenReturn(Mono.just(page));

        StepVerifier.create(controller.mouvements(jeton(VENDEUR), pid, vid, null, null))
                .expectNext(page).verifyComplete();
        verify(produits).mouvements(VENDEUR, pid, vid, 0, 20);
    }

    @Test
    @DisplayName("stock de la boutique délègue avec le sujet du jeton")
    void stock() {
        List<StockLigneResponse> lignes = List.of();
        when(produits.stockDeLaBoutique(VENDEUR)).thenReturn(Mono.just(lignes));

        StepVerifier.create(controller.stock(jeton(VENDEUR))).expectNext(lignes).verifyComplete();
        verify(produits).stockDeLaBoutique(VENDEUR);
    }

    @Test
    @DisplayName("supprimer un article passe le sujet du jeton")
    void supprimer() {
        UUID pid = UUID.randomUUID();
        when(produits.supprimer(VENDEUR, pid)).thenReturn(Mono.empty());

        StepVerifier.create(controller.supprimer(jeton(VENDEUR), pid)).verifyComplete();
        verify(produits).supprimer(VENDEUR, pid);
    }

    // ------------------------------------------------------------- helpers

    private static BoutiqueResponse boutique(UUID id) {
        return new BoutiqueResponse(id, null, "Sankadi", null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null,
                StatutBoutique.APPROUVEE, null, null, null, LocalDateTime.now(), null, null);
    }
}
