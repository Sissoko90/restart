package com.restart.market_service.service.impl;

import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.dto.request.AjustementStockRequest;
import com.restart.market_service.dto.request.CaracteristiqueRequest;
import com.restart.market_service.dto.request.CorrectionProduitRequest;
import com.restart.market_service.dto.request.CreationProduitRequest;
import com.restart.market_service.dto.request.PhotoRequest;
import com.restart.market_service.dto.request.VarianteRequest;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.entities.Produit;
import com.restart.market_service.entities.ProduitPhoto;
import com.restart.market_service.entities.ProduitVariante;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.enums.StatutModeration;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.repository.BoutiqueRepository;
import com.restart.market_service.repository.MouvementStockRepository;
import com.restart.market_service.repository.ProduitCaracteristiqueRepository;
import com.restart.market_service.repository.ProduitPhotoRepository;
import com.restart.market_service.repository.ProduitPointCleRepository;
import com.restart.market_service.repository.ProduitRepository;
import com.restart.market_service.repository.ProduitVarianteRepository;
import com.restart.market_service.metrics.MarketMetrics;
import com.restart.market_service.security.PorteeDuCatalogue;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le catalogue et la gestion des articles.
 *
 * <p>La regle centrale pincee ici : <b>toute ecriture repart EN_ATTENTE</b>.
 * Sans elle, il suffirait de faire approuver un article anodin puis de le
 * remplacer, et la moderation ne servirait a rien.
 */
@DisplayName("ProduitServiceImpl")
class ProduitServiceImplTest {

    private static final String MOI = "u-1";
    private static final UUID MA_BOUTIQUE = UUID.randomUUID();

    private ProduitRepository produits;
    private ProduitPhotoRepository photos;
    private ProduitVarianteRepository variantes;
    private ProduitCaracteristiqueRepository caracteristiques;
    private ProduitPointCleRepository pointsCles;
    private MouvementStockRepository mouvements;
    private BoutiqueRepository boutiques;
    private ClientMedia media;
    private MarketMetrics metriques;
    private SimpleMeterRegistry registre;
    private ProduitServiceImpl service;

    /** Les identifiants observes a l'entree de save(), avant toute assignation. */
    private final List<UUID> identifiantsALEcriture = new java.util.ArrayList<>();

    @BeforeEach
    void preparer() {
        produits = mock(ProduitRepository.class);
        photos = mock(ProduitPhotoRepository.class);
        variantes = mock(ProduitVarianteRepository.class);
        caracteristiques = mock(ProduitCaracteristiqueRepository.class);
        pointsCles = mock(ProduitPointCleRepository.class);
        mouvements = mock(MouvementStockRepository.class);
        boutiques = mock(BoutiqueRepository.class);
        media = mock(ClientMedia.class);

        // Le simulacre imite la BASE : elle rend la ligne AVEC son
        // identifiant. Sans cela, l'enrichissement recevrait un identifiant nul
        // et echouerait sur « the iterator returned a null value » — un echec
        // du test, pas du code.
        //
        // L'identifiant au moment de l'ECRITURE est releve avant d'etre pose :
        // c'est lui qui dit si le service a respecte la regle « ne jamais
        // appeler setId() avant une ecriture ».
        identifiantsALEcriture.clear();
        when(produits.save(any())).thenAnswer(a -> {
            Produit produit = a.getArgument(0);
            identifiantsALEcriture.add(produit.getId());
            if (produit.getId() == null) {
                produit.setId(UUID.randomUUID());
            }
            return Mono.just(produit);
        });
        when(photos.findByProduitIdOrderByPositionAsc(any())).thenReturn(Flux.empty());
        when(photos.deleteByProduitId(any())).thenReturn(Mono.empty());
        when(photos.saveAll(anyList())).thenReturn(Flux.empty());
        when(variantes.findByProduitId(any())).thenReturn(Flux.empty());
        when(caracteristiques.findByProduitIdOrderByPositionAsc(any())).thenReturn(Flux.empty());
        when(pointsCles.findByProduitIdOrderByPositionAsc(any())).thenReturn(Flux.empty());
        when(pointsCles.deleteByProduitId(any())).thenReturn(Mono.empty());
        when(pointsCles.saveAll(anyList())).thenReturn(Flux.empty());
        when(media.liensSignes(anyList())).thenReturn(Mono.just(Map.of()));
        // any(UUID.class) et non any() : ReactiveCrudRepository declare aussi
        // findById(Publisher), donc la surcharge serait ambigue.
        when(boutiques.findById(any(UUID.class)))
                .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));

        registre = new SimpleMeterRegistry();
        metriques = new MarketMetrics(registre);
        service = new ProduitServiceImpl(produits, photos, variantes, caracteristiques,
                pointsCles, mouvements, boutiques, media, metriques);
    }

    private static Boutique boutique(StatutBoutique statut) {
        Boutique boutique = new Boutique();
        boutique.setId(MA_BOUTIQUE);
        boutique.setAuthUserId(MOI);
        boutique.setNom("Sankadi");
        boutique.setStatut(statut);
        boutique.setPays("ML");
        return boutique;
    }

    private static CreationProduitRequest demande() {
        return new CreationProduitRequest("Bazin riche", "Qualite superieure",
                25_000L, null, null, true, false);
    }

    private static Produit approuve() {
        Produit produit = new Produit();
        produit.setId(UUID.randomUUID());
        produit.setBoutiqueId(MA_BOUTIQUE);
        produit.setNom("Bazin");
        produit.setPrix(1000L);
        produit.setPays("ML");
        produit.setAccessibleParticulier(Boolean.TRUE);
        produit.setAccessiblePro(Boolean.FALSE);
        produit.setStatutModeration(StatutModeration.APPROUVE);
        produit.setMotifDecision("ancien motif");
        produit.setActif(Boolean.TRUE);
        return produit;
    }

    // ==================================================================
    @Nested
    @DisplayName("La creation")
    class Creation {

        @Test
        @DisplayName("exige une boutique APPROUVEE, et le dit")
        void boutiqueApprouveeExigee() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.EN_ATTENTE)));

            StepVerifier.create(service.creer(MOI, demande()))
                    .expectErrorSatisfies(e -> assertThat(e)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("pas encore approuvee"))
                    .verify();
            verify(produits, never()).save(any());
        }

        @Test
        @DisplayName("l'article NAIT en attente, actif, au pays de la boutique")
        void etatInitial() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));

            service.creer(MOI, demande()).block();

            var capture = ArgumentCaptor.forClass(Produit.class);
            verify(produits).save(capture.capture());
            Produit cree = capture.getValue();
            assertThat(cree.getStatutModeration()).isEqualTo(StatutModeration.EN_ATTENTE);
            assertThat(cree.getActif()).isTrue();
            assertThat(cree.getPays())
                    .withFailMessage("""
                            Le pays ne vient pas de la boutique.

                            Il decide de la visibilite : le laisser venir d'ailleurs \
                            permettrait d'elargir sa portee.""")
                    .isEqualTo("ML");
            assertThat(identifiantsALEcriture)
                    .withFailMessage("""
                            L'identifiant a ete pose AVANT l'ecriture.

                            R2DBC decide qu'une ligne est neuve a l'identifiant nul. \
                            Un identifiant deja pose fait emettre un UPDATE pour une \
                            ligne jamais inseree, et le save() est sans effet.""")
                    .containsExactly((UUID) null);
        }

        @Test
        @DisplayName("sans devise, applique celle du marche plutot que nul")
        void devisePardefaut() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));

            service.creer(MOI, demande()).block();

            var capture = ArgumentCaptor.forClass(Produit.class);
            verify(produits).save(capture.capture());
            assertThat(capture.getValue().getDevise())
                    .withFailMessage("La devise est nulle : la base la refuse.")
                    .isEqualTo("XOF");
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Toute ecriture repart EN ATTENTE")
    class RetourEnModeration {

        @Test
        @DisplayName("modifier un article approuve efface aussi son ancien motif")
        void modificationRenvoie() {
            Produit p = approuve();
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));

            service.modifier(MOI, p.getId(), demande()).block();

            assertThat(p.getStatutModeration()).isEqualTo(StatutModeration.EN_ATTENTE);
            assertThat(p.getMotifDecision())
                    .withFailMessage("""
                            L'ancien motif de decision survit a la modification.

                            Le vendeur lirait le motif d'un refus qui ne porte plus \
                            sur ce qu'il vient d'ecrire.""")
                    .isNull();
            assertThat(p.getDecidePar()).isNull();
        }

        @Test
        @DisplayName("remplacer les photos renvoie aussi en moderation")
        void photosRenvoient() {
            Produit p = approuve();
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));

            service.remplacerLesPhotos(MOI, p.getId(),
                    List.of(new PhotoRequest("doc-1", 0, true))).block();

            assertThat(p.getStatutModeration()).isEqualTo(StatutModeration.EN_ATTENTE);
        }

        /**
         * LA SEULE ECRITURE QUI NE RENVOIE PAS.
         *
         * <p>Retirer un article de la vitrine ne change pas son contenu. C'est
         * pour cela que l'operation a son propre endpoint.
         */
        @Test
        @DisplayName("retirer de la vitrine ne renvoie PAS en moderation")
        void activationNeRenvoiePas() {
            Produit p = approuve();
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));

            service.changerLActivation(MOI, p.getId(), false).block();

            assertThat(p.getActif()).isFalse();
            assertThat(p.getStatutModeration())
                    .withFailMessage("""
                            Retirer un article de la vitrine le renvoie en moderation.

                            Son contenu n'a pas change : la file se remplirait \
                            d'articles deja valides.""")
                    .isEqualTo(StatutModeration.APPROUVE);
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("La propriete")
    class Propriete {

        @Test
        @DisplayName("l'article d'autrui est INTROUVABLE, pas interdit")
        void articleDAutrui() {
            Produit sien = approuve();
            sien.setBoutiqueId(UUID.randomUUID());
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(sien));

            StepVerifier.create(service.modifier(MOI, sien.getId(), demande()))
                    .expectErrorSatisfies(e -> assertThat(e)
                            .isInstanceOf(MarketException.class)
                            .hasMessageContaining("404"))
                    .verify();
        }

        @Test
        @DisplayName("sans boutique du tout : introuvable")
        void sansBoutique() {
            when(boutiques.findByAuthUserId(MOI)).thenReturn(Mono.empty());

            StepVerifier.create(service.modifier(MOI, UUID.randomUUID(), demande()))
                    .expectError(MarketException.class)
                    .verify();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les photos")
    class Photos {

        /**
         * La base porte un index unique PARTIEL sur la photo principale.
         *
         * <p>Le refus est donne AVANT l'ecriture pour que le message parle de
         * l'intention et non d'une contrainte.
         */
        @Test
        @DisplayName("refuse DEUX photos principales, avant toute ecriture")
        void deuxPrincipales() {
            StepVerifier.create(service.remplacerLesPhotos(MOI, UUID.randomUUID(),
                            List.of(new PhotoRequest("a", 0, true),
                                    new PhotoRequest("b", 1, true))))
                    .expectErrorSatisfies(e -> assertThat(e)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("Une seule photo"))
                    .verify();
            verify(photos, never()).deleteByProduitId(any());
        }

        @Test
        @DisplayName("ne garde que l'identifiant du document")
        void seulementLIdentifiant() {
            Produit p = approuve();
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));

            service.remplacerLesPhotos(MOI, p.getId(),
                    List.of(new PhotoRequest("doc-7", null, false))).block();

            var capture = ArgumentCaptor.forClass(List.class);
            verify(photos).saveAll(capture.capture());
            List<ProduitPhoto> posees = capture.getValue();
            assertThat(posees).hasSize(1);
            assertThat(posees.get(0).getDocumentId()).isEqualTo("doc-7");
            assertThat(posees.get(0).getPosition())
                    .withFailMessage("Sans position fournie, l'ordre d'envoi fait foi.")
                    .isZero();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les metriques sont ALIMENTEES")
    class Metriques {

        /**
         * Une metrique declaree n'est pas une metrique alimentee.
         *
         * <p>{@code MarketMetrics} enregistre ses compteurs a zero dans son
         * constructeur, pour qu'une alerte puisse porter sur zero. La serie est
         * donc VISIBLE meme sans appelant — et un panneau affiche une ligne
         * plate que rien ne distingue d'une absence d'incident.
         *
         * <p>Mesure du 2026-11-13 : trois des cinq metriques de ce module
         * etaient dans ce cas.
         */
        @Test
        @DisplayName("un refus de portee est COMPTE")
        void refusCompte() {
            var portee = new PorteeDuCatalogue("u-1", "SN", null, false, false);
            when(produits.parIdentifiantVisible(any(), anyBoolean(), any(),
                    anyBoolean(), anyString())).thenReturn(Mono.empty());

            double avant = compteur(MarketMetrics.HORS_PORTEE);
            service.fiche(portee, UUID.randomUUID()).onErrorResume(e -> Mono.empty()).block();

            assertThat(compteur(MarketMetrics.HORS_PORTEE))
                    .withFailMessage("""
                            Un refus de portee n'est pas compte.

                            La regle de visibilite travaillerait sans laisser de trace, \
                            et une campagne de sondage passerait inapercue.""")
                    .isEqualTo(avant + 1);
        }

        /**
         * Une photo non signee est OMISE de la reponse : la fiche s'affiche
         * sans elle, et aucune erreur HTTP ne le signale. Sans ce compteur, un
         * catalogue entier peut perdre ses images en silence.
         */
        @Test
        @DisplayName("une photo non signee est COMPTEE")
        void photoNonSigneeComptee() {
            Produit p = approuve();
            var photo = new ProduitPhoto();
            photo.setProduitId(p.getId());
            photo.setDocumentId("doc-absent");
            photo.setPosition(0);
            photo.setPrincipale(Boolean.TRUE);

            when(photos.findByProduitIdOrderByPositionAsc(any())).thenReturn(Flux.just(photo));
            // media-service ne signe pas ce document : la carte revient VIDE.
            when(media.liensSignes(anyList())).thenReturn(Mono.just(Map.of()));
            when(produits.parIdentifiantVisible(any(), anyBoolean(), any(),
                    anyBoolean(), any())).thenReturn(Mono.just(p));

            double avant = compteur(MarketMetrics.PHOTOS_NON_SIGNEES);
            var reponse = service.fiche(
                    new PorteeDuCatalogue("u-1", "ML", MA_BOUTIQUE, true, false),
                    p.getId()).block();

            assertThat(compteur(MarketMetrics.PHOTOS_NON_SIGNEES))
                    .withFailMessage("Une photo non signable n'est pas comptee : la "
                            + "degradation reste silencieuse.")
                    .isEqualTo(avant + 1);
            assertThat(reponse.photos())
                    .withFailMessage("Un identifiant non signe est rendu tel quel : le "
                            + "client recevrait un lien qu'il ne peut pas suivre.")
                    .isEmpty();
        }

        @Test
        @DisplayName("le rendu d'une page de catalogue est CHRONOMETRE")
        void catalogueChronometre() {
            var portee = new PorteeDuCatalogue("u-1", "ML", null, false, false);
            when(produits.catalogue(anyBoolean(), any(), anyBoolean(), anyString(),
                    any(), any(), any(), anyInt(), anyInt())).thenReturn(Flux.empty());
            when(produits.compterLeCatalogue(anyBoolean(), any(), anyBoolean(),
                    anyString(), any(), any(), any())).thenReturn(Mono.just(0L));

            long avant = metriques.dureeDuCatalogue().count();
            service.catalogue(portee, null, null, null, 0, 20).block();

            assertThat(metriques.dureeDuCatalogue().count())
                    .withFailMessage("""
                            Le rendu du catalogue n'est pas chronometre.

                            L'alerte CatalogueRalenti compare le 95e centile a celui de \
                            la veille : sans mesure, elle ne se declenche jamais.""")
                    .isEqualTo(avant + 1);
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le catalogue")
    class Catalogue {

        /**
         * Les quatre champs de la portee arrivent jusqu'a la requete.
         *
         * <p>Si l'un d'eux etait perdu en route, la clause SQL s'evaluerait sur
         * une valeur par defaut — et montrerait trop.
         */
        @Test
        @DisplayName("transmet la portee entiere au depot")
        void porteeTransmise() {
            var portee = new PorteeDuCatalogue("u-1", "ML", MA_BOUTIQUE, true, false);
            when(produits.catalogue(anyBoolean(), any(), anyBoolean(), anyString(),
                    any(), any(), any(), anyInt(), anyInt())).thenReturn(Flux.empty());
            when(produits.compterLeCatalogue(anyBoolean(), any(), anyBoolean(),
                    anyString(), any(), any(), any())).thenReturn(Mono.just(0L));

            service.catalogue(portee, null, null, null, 2, 10).block();

            verify(produits).catalogue(eq(false), eq(MA_BOUTIQUE), eq(true), eq("ML"),
                    eq(null), eq(null), eq(null), eq(10), eq(20));
            verify(produits).compterLeCatalogue(eq(false), eq(MA_BOUTIQUE), eq(true),
                    eq("ML"), eq(null), eq(null), eq(null));
        }

        /**
         * Le defaut que ce test ferme.
         *
         * <p>Il y avait deux branches : une requete « catalogue » qui portait
         * la categorie, et une requete « recherche » qui ne la portait pas.
         * Choisir un rayon puis taper un mot rendait TOUT le catalogue, le
         * rayon reste affiche a l'ecran comme s'il filtrait — un 200 avec le
         * mauvais ensemble, donc rien d'anormal a voir.
         */
        @Test
        @DisplayName("un rayon et un mot-cle se CUMULENT")
        void categorieEtRechercheSeCumulent() {
            var portee = new PorteeDuCatalogue("u-1", "ML", null, false, false);
            UUID rayon = UUID.randomUUID();
            when(produits.catalogue(anyBoolean(), any(), anyBoolean(), anyString(),
                    any(), any(), any(), anyInt(), anyInt())).thenReturn(Flux.empty());
            when(produits.compterLeCatalogue(anyBoolean(), any(), anyBoolean(),
                    anyString(), any(), any(), any())).thenReturn(Mono.just(0L));

            service.catalogue(portee, rayon, null, "bazin", 0, 20).block();

            verify(produits).catalogue(eq(false), eq(null), eq(false), eq("ML"),
                    eq(rayon), eq(null), eq("%bazin%"), eq(20), eq(0));
            verify(produits).compterLeCatalogue(eq(false), eq(null), eq(false),
                    eq("ML"), eq(rayon), eq(null), eq("%bazin%"));
        }

        /**
         * La vitrine d'une boutique passe par le catalogue, pas par un chemin
         * a elle.
         *
         * <p>Un chemin {@code /boutiques/{id}/produits} serait un second
         * detenteur de la regle de visibilite. Le filtre arrive donc jusqu'au
         * depot a cote des deux autres, et la clause de visibilite reste la
         * seule a decider ce qui sort.
         */
        @Test
        @DisplayName("le filtre de vitrine arrive jusqu'au depot")
        void vitrineTransmise() {
            var portee = new PorteeDuCatalogue("u-1", "ML", null, false, false);
            UUID vitrine = UUID.randomUUID();
            when(produits.catalogue(anyBoolean(), any(), anyBoolean(), anyString(),
                    any(), any(), any(), anyInt(), anyInt())).thenReturn(Flux.empty());
            when(produits.compterLeCatalogue(anyBoolean(), any(), anyBoolean(),
                    anyString(), any(), any(), any())).thenReturn(Mono.just(0L));

            service.catalogue(portee, null, vitrine, null, 1, 12).block();

            verify(produits).catalogue(eq(false), eq(null), eq(false), eq("ML"),
                    eq(null), eq(vitrine), eq(null), eq(12), eq(12));
            verify(produits).compterLeCatalogue(eq(false), eq(null), eq(false),
                    eq("ML"), eq(null), eq(vitrine), eq(null));
        }

        @Test
        @DisplayName("une fiche hors portee est introuvable")
        void ficheHorsPortee() {
            var portee = new PorteeDuCatalogue("u-1", "SN", null, false, false);
            UUID id = UUID.randomUUID();
            when(produits.parIdentifiantVisible(eq(id), anyBoolean(), any(),
                    anyBoolean(), anyString())).thenReturn(Mono.empty());

            StepVerifier.create(service.fiche(portee, id))
                    .expectError(MarketException.class)
                    .verify();
        }
    }

    /**
     * La valeur d'un compteur, lue dans le registre du test.
     *
     * <p>Cette lecture vivait dans {@code MarketMetrics}, en methode publique,
     * sous le motif qu'un test ne devait pas avoir a reconstruire le nom de la
     * metrique. Le motif etait FAUX : les noms sont des constantes publiques de
     * cette classe, et ce test les nommait deja. La methode n'avait donc aucun
     * appelant de production — et c'est exactement ce que
     * {@code MetriquesDesAlertesTest} refuse, a juste titre : une classe de
     * metriques dont une methode publique n'est jamais appelee est soit une
     * metrique morte, soit du code de test egare dans le code livre.
     *
     * <p>Exclure du garde-fou les methodes qui RENDENT une valeur aurait ete
     * la correction facile, et elle aurait ouvert un angle mort :
     * {@code ProjectMetrics.startUserRegistrationTimer()} rend un
     * {@code Timer.Sample} et alimente bel et bien une metrique.
     */
    private double compteur(String nom) {
        var compteur = registre.find(nom).counter();
        return compteur == null ? 0d : compteur.count();
    }

    // ==================================================================
    @Nested
    @DisplayName("Promo, stock et correction")
    class PromoStockCorrection {

        private static VarianteRequest variante(long prix, Long ancienPrix, int stock) {
            return new VarianteRequest("SKU-1", "Rouge", "M", prix, ancienPrix,
                    null, null, stock, null);
        }

        @Test
        @DisplayName("un prix barre <= prix est refuse : une promo est une baisse")
        void promoDoitEtreUneBaisse() {
            Produit p = approuve();
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));
            when(variantes.deleteByProduitId(any())).thenReturn(Mono.empty());

            StepVerifier.create(service.remplacerLesVariantes(MOI, p.getId(),
                            List.of(variante(1000L, 1000L, 5))))
                    .expectErrorSatisfies(e -> assertThat(e)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("superieur"))
                    .verify();
            verify(variantes, never()).saveAll(anyList());
        }

        @Test
        @DisplayName("un prix barre > prix est accepte")
        void promoValide() {
            Produit p = approuve();
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));
            when(variantes.deleteByProduitId(any())).thenReturn(Mono.empty());
            when(variantes.saveAll(anyList())).thenReturn(Flux.empty());

            StepVerifier.create(service.remplacerLesVariantes(MOI, p.getId(),
                            List.of(variante(800L, 1000L, 5))))
                    .verifyComplete();
            verify(variantes).saveAll(anyList());
        }

        @Test
        @DisplayName("ajuster le stock journalise et NE renvoie PAS en moderation")
        void ajustementSansRemoderation() {
            Produit p = approuve();
            UUID varianteId = UUID.randomUUID();
            ProduitVariante v = new ProduitVariante();
            v.setId(varianteId);
            v.setProduitId(p.getId());
            v.setStock(10);
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(boutique(StatutBoutique.APPROUVEE)));
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));
            when(variantes.findById(varianteId)).thenReturn(Mono.just(v));
            when(variantes.ajusterStock(eq(varianteId), eq(3))).thenReturn(Mono.just(1));
            when(mouvements.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));

            StepVerifier.create(service.ajusterStock(MOI, p.getId(), varianteId,
                            new AjustementStockRequest(3, "inventaire")))
                    .assertNext(m -> {
                        assertThat(m.quantite()).isEqualTo(-7); // 3 - 10
                        assertThat(m.stockAvant()).isEqualTo(10);
                        assertThat(m.stockApres()).isEqualTo(3);
                    })
                    .verifyComplete();
            // Le statut n'a pas ete touche : aucun save(produit) de re-moderation.
            verify(produits, never()).save(any());
            verify(mouvements).save(any());
        }

        @Test
        @DisplayName("corriger un article EN ATTENTE change le rayon et le texte, sans decider")
        void correctionEnAttente() {
            Produit p = approuve();
            p.setStatutModeration(StatutModeration.EN_ATTENTE);
            UUID nouveauRayon = UUID.randomUUID();
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));
            when(caracteristiques.deleteByProduitId(any())).thenReturn(Mono.empty());
            when(caracteristiques.saveAll(anyList())).thenReturn(Flux.empty());

            StepVerifier.create(service.corrigerProduit(p.getId(),
                            new CorrectionProduitRequest("Bazin riche corrige", "Texte propre",
                                    null, nouveauRayon, null, null,
                                    List.of(new CaracteristiqueRequest("Matiere", "Coton")), null)))
                    .assertNext(r -> {
                        assertThat(r.nom()).isEqualTo("Bazin riche corrige");
                        assertThat(r.categorieId()).isEqualTo(nouveauRayon);
                        assertThat(r.statutModeration()).isEqualTo(StatutModeration.EN_ATTENTE);
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("corriger un article deja APPROUVE est refuse")
        void correctionRefuseeSiDecide() {
            Produit p = approuve(); // statut APPROUVE
            when(produits.findById(any(UUID.class))).thenReturn(Mono.just(p));

            StepVerifier.create(service.corrigerProduit(p.getId(),
                            new CorrectionProduitRequest("x", null, null, null, null, null, null, null)))
                    .expectErrorSatisfies(e -> assertThat(e)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("plus en attente"))
                    .verify();
            verify(produits, never()).save(any());
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Visibles par identifiants (reco analytics)")
    class VisiblesParIds {

        /**
         * Une liste de candidats vide ne doit jamais devenir un {@code IN ()}.
         *
         * <p>analytics envoie les identifiants d'un classement de popularite a
         * revalider. Au demarrage (base neuve) ce classement peut etre vide. Une
         * requete {@code ... WHERE id IN ()} est une erreur SQL : le court-circuit
         * rend la liste vide SANS toucher au depot.
         */
        @Test
        @DisplayName("liste vide : court-circuit, le depot n'est pas interroge")
        void listeVideSansRequete() {
            var portee = new PorteeDuCatalogue("u-1", "ML", null, false, false);

            StepVerifier.create(service.visiblesParIds(portee, List.of()))
                    .assertNext(liste -> assertThat(liste).isEmpty())
                    .verifyComplete();

            verify(produits, never()).parIdentifiantsVisibles(anyList(), anyBoolean(),
                    any(), anyBoolean(), any());
        }

        /**
         * La portee ENTIERE atteint la clause de visibilite.
         *
         * <p>C'est la meme exigence que pour le catalogue : si l'un des quatre
         * champs (administrateur, boutique, professionnel, pays) etait perdu en
         * route, la reco pourrait recommander un article hors portee. La regle de
         * visibilite reste celle de market (seul detenteur) ; ce chemin ne fait que
         * la rejouer sur un sous-ensemble d'identifiants.
         */
        @Test
        @DisplayName("transmet la portee entiere au depot et rend les cartes visibles")
        void porteeTransmise() {
            var portee = new PorteeDuCatalogue("u-1", "ML", MA_BOUTIQUE, true, false);
            Produit visible = approuve();
            UUID id = visible.getId();
            when(produits.parIdentifiantsVisibles(anyList(), anyBoolean(), any(),
                    anyBoolean(), any())).thenReturn(Flux.just(visible));

            StepVerifier.create(service.visiblesParIds(portee, List.of(id)))
                    .assertNext(liste -> assertThat(liste).hasSize(1))
                    .verifyComplete();

            // administrateur=false, boutiqueId=MA_BOUTIQUE, professionnel=true, pays="ML".
            verify(produits).parIdentifiantsVisibles(eq(List.of(id)), eq(false),
                    eq(MA_BOUTIQUE), eq(true), eq("ML"));
        }

        /**
         * Un identifiant que la clause de visibilite ecarte est simplement ABSENT.
         *
         * <p>Si analytics demande dix produits et que la portee n'en laisse voir
         * aucun (mauvais pays, tous en moderation), la reponse est une liste vide,
         * jamais une erreur : la reco se replie alors sur rien a afficher.
         */
        @Test
        @DisplayName("aucun visible : liste vide, pas d'erreur")
        void aucunVisible() {
            var portee = new PorteeDuCatalogue("u-1", "SN", null, false, false);
            when(produits.parIdentifiantsVisibles(anyList(), anyBoolean(), any(),
                    anyBoolean(), any())).thenReturn(Flux.empty());

            StepVerifier.create(service.visiblesParIds(portee, List.of(UUID.randomUUID())))
                    .assertNext(liste -> assertThat(liste).isEmpty())
                    .verifyComplete();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Categories par identifiants (projection analytics)")
    class CategoriesParIds {

        /**
         * Une liste vide ne devient jamais un {@code IN ()} : court-circuit.
         */
        @Test
        @DisplayName("liste vide : court-circuit, le depot n'est pas interroge")
        void listeVideSansRequete() {
            StepVerifier.create(service.categoriesParIds(List.of()))
                    .assertNext(liste -> assertThat(liste).isEmpty())
                    .verifyComplete();

            verify(produits, never()).findAllById(anyList());
        }

        /**
         * La projection rend {@code (produitId, categorieId)} des produits qui
         * EXISTENT ; un identifiant inconnu (forge) est absent, un produit sans
         * categorie rend {@code null}.
         *
         * <p>Pas de portee, pas de visibilite : c'est le contrat de cette surface
         * (existence + categorie). On verifie qu'aucun autre champ ne sort.
         */
        @Test
        @DisplayName("projette id+categorie des produits existants ; l'inconnu est absent")
        void projetteLesExistants() {
            Produit avecCategorie = new Produit();
            avecCategorie.setId(UUID.randomUUID());
            UUID categorie = UUID.randomUUID();
            avecCategorie.setCategorieId(categorie);

            Produit sansCategorie = new Produit();
            sansCategorie.setId(UUID.randomUUID());
            sansCategorie.setCategorieId(null);

            UUID inconnu = UUID.randomUUID(); // forge : findAllById ne le rend pas

            when(produits.findAllById(anyList()))
                    .thenReturn(Flux.just(avecCategorie, sansCategorie));

            StepVerifier.create(service.categoriesParIds(
                            List.of(avecCategorie.getId(), sansCategorie.getId(), inconnu)))
                    .assertNext(liste -> {
                        assertThat(liste).hasSize(2);
                        assertThat(liste)
                                .withFailMessage("La projection doit porter la categorie reelle "
                                        + "du produit, null si absente, et ignorer l'inconnu : %s", liste)
                                .anySatisfy(pc -> {
                                    assertThat(pc.produitId()).isEqualTo(avecCategorie.getId());
                                    assertThat(pc.categorieId()).isEqualTo(categorie);
                                })
                                .anySatisfy(pc -> {
                                    assertThat(pc.produitId()).isEqualTo(sansCategorie.getId());
                                    assertThat(pc.categorieId()).isNull();
                                });
                        assertThat(liste).noneSatisfy(pc ->
                                assertThat(pc.produitId()).isEqualTo(inconnu));
                    })
                    .verifyComplete();
        }
    }
}
