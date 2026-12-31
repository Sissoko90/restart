package com.restart.market_service.service.impl;

import com.restart.market_service.cache.CacheDePortee;
import com.restart.market_service.client.ClientDelivery;
import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.client.ClientProfilUtilisateur;
import com.restart.market_service.dto.request.CreationBoutiqueRequest;
import com.restart.market_service.dto.request.PieceJustificativeRequest;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.entities.BoutiqueDocument;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.enums.TypeDocumentBoutique;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.repository.BoutiqueDocumentRepository;
import com.restart.market_service.repository.BoutiqueRepository;
import com.restart.market_service.repository.ProduitRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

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
 * Le cycle de vie d'une boutique.
 *
 * <p>Ces tests portent sur des REGLES METIER, pas sur du passage de donnees :
 * une personne ne tient qu'une boutique, le pays vient d'ailleurs, et modifier
 * les pieces d'un dossier valide renvoie en moderation.
 */
@DisplayName("BoutiqueServiceImpl")
class BoutiqueServiceImplTest {

    private static final String MOI = "u-1";

    private BoutiqueRepository boutiques;
    private BoutiqueDocumentRepository pieces;
    private ProduitRepository produits;
    private ClientProfilUtilisateur profils;
    private ClientMedia media;
    private ClientDelivery delivery;
    private CacheDePortee cache;
    private PublicateurDeNotificationMarket notifications;
    private BoutiqueServiceImpl service;

    @BeforeEach
    void preparer() {
        boutiques = mock(BoutiqueRepository.class);
        pieces = mock(BoutiqueDocumentRepository.class);
        produits = mock(ProduitRepository.class);
        when(produits.propagerLePays(any(), anyString())).thenReturn(Mono.empty());
        profils = mock(ClientProfilUtilisateur.class);
        // Par defaut, le profil rend le MEME pays que la boutique : la
        // modification ne doit alors rien propager.
        when(profils.pour(anyString())).thenReturn(
                Mono.just(new ClientProfilUtilisateur.Profil("ML", "USER",
                        "vendeur@exemple.invalid")));
        media = mock(ClientMedia.class);
        // Aucune image dans les boutiques de test (logo/couverture nuls) : le
        // signeur court-circuite et n'appelle pas media. Le stub couvre malgre
        // tout tout chemin qui demanderait des liens.
        when(media.liensSignes(any())).thenReturn(Mono.just(java.util.Map.of()));
        // Par defaut le dossier vendeur est COMPLET (pret=true) : l'ouverture
        // de boutique passe la verification des pieces exigees. Un test dedie
        // peut re-stubber pret=false pour verifier le refus.
        when(media.statutVendeur(anyString())).thenReturn(
                Mono.just(new ClientMedia.StatutVendeur(true, java.util.List.of())));
        // Par defaut le compte n'est PAS partenaire logistique : l'ouverture passe
        // le garde-fou bidirectionnel. Un test dedie re-stubbe a true.
        delivery = mock(ClientDelivery.class);
        when(delivery.estPartenaireLogistique(anyString())).thenReturn(Mono.just(false));
        cache = mock(CacheDePortee.class);
        when(cache.evincer(anyString())).thenReturn(Mono.empty());
        when(boutiques.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));
        notifications = mock(PublicateurDeNotificationMarket.class);
        when(notifications.diffuserAuxAdmins(anyString(), any())).thenReturn(Mono.empty());
        // Galerie d'affiches : vide par defaut (aucune), pour que la vitrine
        // n'echoue pas sur un depot non stubbe.
        var galerie = mock(com.restart.market_service.repository.BoutiqueImageRepository.class);
        when(galerie.findByBoutiqueIdOrderByOrdreAsc(any()))
                .thenReturn(reactor.core.publisher.Flux.empty());
        service = new BoutiqueServiceImpl(boutiques, pieces, produits, profils, media, delivery, cache,
                notifications, galerie);
    }

    private static CreationBoutiqueRequest demande(String rccm, String nif) {
        return new CreationBoutiqueRequest("Sankadi", "Boutique de gros et de detail a Bamako", rccm, nif,
                "Bamako", "Rue 100", "+22300000000", "contact@sankadi.ml",
                null, null,
                BoutiqueServiceImpl.VERSION_CONDITIONS);
    }

    private static Boutique existante(StatutBoutique statut) {
        Boutique boutique = new Boutique();
        boutique.setId(UUID.randomUUID());
        boutique.setAuthUserId(MOI);
        boutique.setNom("Sankadi");
        boutique.setStatut(statut);
        boutique.setRccm("R1");
        boutique.setNif("N1");
        boutique.setPays("ML");
        return boutique;
    }

    // ==================================================================
    @Nested
    @DisplayName("L'ouverture")
    class Ouverture {

        @Test
        @DisplayName("lit le pays chez user-service et NAIT en attente")
        void paysEtStatut() {
            when(boutiques.findByAuthUserId(MOI)).thenReturn(Mono.empty());
            when(profils.pour(MOI)).thenReturn(
                    Mono.just(new ClientProfilUtilisateur.Profil("ML", "USER", "v@exemple.invalid")));

            StepVerifier.create(service.ouvrir(MOI, demande("R1", "N1")))
                    .assertNext(reponse -> {
                        assertThat(reponse.pays()).isEqualTo("ML");
                        assertThat(reponse.statut()).isEqualTo(StatutBoutique.EN_ATTENTE);
                    })
                    .verifyComplete();
        }

        /**
         * L'identifiant est produit par la BASE.
         *
         * <p>Un {@code setId()} avant l'ecriture ferait emettre un UPDATE pour
         * une ligne jamais inseree, et le {@code save()} serait silencieusement
         * sans effet.
         */
        @Test
        @DisplayName("ne pose JAMAIS l'identifiant avant l'ecriture")
        void identifiantLaisseALaBase() {
            when(boutiques.findByAuthUserId(MOI)).thenReturn(Mono.empty());
            when(profils.pour(MOI)).thenReturn(
                    Mono.just(new ClientProfilUtilisateur.Profil("ML", "USER", "v@exemple.invalid")));

            service.ouvrir(MOI, demande("R1", "N1")).block();

            var capture = ArgumentCaptor.forClass(Boutique.class);
            verify(boutiques).save(capture.capture());
            assertThat(capture.getValue().getId())
                    .withFailMessage("""
                            L'identifiant a ete pose avant l'ecriture.

                            R2DBC decide qu'une ligne est neuve a l'identifiant nul. \
                            Un identifiant deja pose fait emettre un UPDATE pour une \
                            ligne jamais inseree, et le save() est sans effet.""")
                    .isNull();
        }

        @Test
        @DisplayName("refuse une SECONDE boutique, avec un motif")
        void uneSeuleParCompte() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));

            StepVerifier.create(service.ouvrir(MOI, demande("R1", "N1")))
                    .expectErrorSatisfies(erreur -> assertThat(erreur)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("deja une boutique"))
                    .verify();
            verify(boutiques, never()).save(any());
        }

        @Test
        @DisplayName("refuse un partenaire logistique, et n'ecrit rien (garde-fou bidirectionnel)")
        void refusePartenaireLogistique() {
            when(boutiques.findByAuthUserId(MOI)).thenReturn(Mono.empty());
            when(delivery.estPartenaireLogistique(MOI)).thenReturn(Mono.just(true));

            StepVerifier.create(service.ouvrir(MOI, demande("R1", "N1")))
                    .expectErrorSatisfies(erreur -> assertThat(erreur)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("partenaire logistique"))
                    .verify();
            verify(boutiques, never()).save(any());
        }

        /**
         * Sans pays, un article ne serait visible de PERSONNE.
         *
         * <p>La clause compare {@code p.pays = :pays} pour tout particulier.
         * Ouvrir une boutique sans pays creerait une vitrine dont rien ne
         * sortirait jamais, sans que son proprietaire comprenne pourquoi.
         */
        @Test
        @DisplayName("refuse sans pays connu, et dit quoi faire")
        void refuseSansPays() {
            when(boutiques.findByAuthUserId(MOI)).thenReturn(Mono.empty());
            when(profils.pour(MOI)).thenReturn(Mono.just(ClientProfilUtilisateur.INCONNU));

            StepVerifier.create(service.ouvrir(MOI, demande("R1", "N1")))
                    .expectErrorSatisfies(erreur -> assertThat(erreur)
                            .isInstanceOf(RefusExplique.class)
                            .hasMessageContaining("Completez votre profil"))
                    .verify();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("La modification")
    class Modification {

        /**
         * LE CONTOURNEMENT QUE CETTE REGLE FERME.
         *
         * <p>Sans elle, il suffirait de faire valider un dossier anodin puis de
         * remplacer le RCCM par un autre.
         */
        @Test
        @DisplayName("changer le RCCM d'une boutique APPROUVEE la renvoie en moderation")
        void rccmModifieRenvoieEnModeration() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));

            StepVerifier.create(service.modifier(MOI, demande("R2", "N1")))
                    .assertNext(reponse -> assertThat(reponse.statut())
                            .isEqualTo(StatutBoutique.EN_ATTENTE))
                    .verifyComplete();
            verify(cache).evincer(MOI);
        }

        @Test
        @DisplayName("changer le NIF produit le meme effet")
        void nifModifieAussi() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));

            StepVerifier.create(service.modifier(MOI, demande("R1", "N2")))
                    .assertNext(reponse -> assertThat(reponse.statut())
                            .isEqualTo(StatutBoutique.EN_ATTENTE))
                    .verifyComplete();
        }

        @Test
        @DisplayName("changer le NOM seul ne la renvoie PAS en moderation")
        void nomSeulNeRenvoiePas() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));

            StepVerifier.create(service.modifier(MOI, demande("R1", "N1")))
                    .assertNext(reponse -> assertThat(reponse.statut())
                            .withFailMessage("""
                                    Un simple changement de nom renvoie en moderation.

                                    La file se remplirait de dossiers deja valides, et \
                                    l'equipe finirait par approuver sans regarder.""")
                            .isEqualTo(StatutBoutique.APPROUVEE))
                    .verifyComplete();
            verify(cache, never()).evincer(anyString());
        }

        /**
         * {@code propagerLePays} n'avait AUCUN appelant.
         *
         * <p>Le pays est recopie depuis user-service a la creation, puis plus
         * jamais relu : un vendeur qui demenage gardait le pays de son
         * inscription, et ses articles restaient visibles du mauvais public.
         */
        @Test
        @DisplayName("un pays change est repris ET propage aux articles")
        void paysChangePropage() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));
            when(profils.pour(MOI)).thenReturn(Mono.just(
                    new ClientProfilUtilisateur.Profil("SN", "USER", "v@exemple.invalid")));

            StepVerifier.create(service.modifier(MOI, demande("R1", "N1")))
                    .assertNext(reponse -> assertThat(reponse.pays()).isEqualTo("SN"))
                    .verifyComplete();

            verify(produits).propagerLePays(any(), eq("SN"));
            verify(cache).evincer(MOI);
        }

        /**
         * Un pays INCHANGE ne doit declencher aucune ecriture.
         *
         * <p>Propager a chaque modification ferait une mise a jour de tous les
         * articles d'une boutique pour un simple changement de numero de
         * telephone.
         */
        @Test
        @DisplayName("un pays inchange ne propage rien")
        void paysInchange() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));

            service.modifier(MOI, demande("R1", "N1")).block();

            verify(produits, never()).propagerLePays(any(), anyString());
        }

        /**
         * Un profil injoignable ne doit RIEN ecraser.
         *
         * <p>Ecraser le pays par nul rendrait les articles invisibles de tous :
         * une panne de user-service viderait les vitrines.
         */
        @Test
        @DisplayName("un profil injoignable laisse le pays intact")
        void profilInjoignable() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));
            when(profils.pour(MOI)).thenReturn(Mono.just(ClientProfilUtilisateur.INCONNU));

            StepVerifier.create(service.modifier(MOI, demande("R1", "N1")))
                    .assertNext(reponse -> assertThat(reponse.pays())
                            .withFailMessage("""
                                    Le pays a ete efface parce que user-service n'a pas \
                                    repondu.

                                    Un article sans pays n'est visible de personne : \
                                    une panne de user-service viderait les vitrines.""")
                            .isEqualTo("ML"))
                    .verifyComplete();
            verify(produits, never()).propagerLePays(any(), anyString());
        }

        @Test
        @DisplayName("refuse de modifier une boutique SUSPENDUE")
        void suspendueNonModifiable() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.SUSPENDUE)));

            StepVerifier.create(service.modifier(MOI, demande("R2", "N2")))
                    .expectError(RefusExplique.class)
                    .verify();
        }

        @Test
        @DisplayName("sans boutique : introuvable")
        void sansBoutique() {
            when(boutiques.findByAuthUserId(MOI)).thenReturn(Mono.empty());
            StepVerifier.create(service.modifier(MOI, demande("R1", "N1")))
                    .expectError(MarketException.class)
                    .verify();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les pieces justificatives")
    class Pieces {

        @Test
        @DisplayName("une piece ajoutee a une boutique APPROUVEE la renvoie en moderation")
        void pieceRenvoieEnModeration() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.APPROUVEE)));
            when(pieces.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));

            StepVerifier.create(service.rattacherUnePiece(MOI,
                            new PieceJustificativeRequest(TypeDocumentBoutique.RCCM, "doc-1")))
                    .verifyComplete();

            var capture = ArgumentCaptor.forClass(Boutique.class);
            verify(boutiques).save(capture.capture());
            assertThat(capture.getValue().getStatut()).isEqualTo(StatutBoutique.EN_ATTENTE);
            verify(cache).evincer(MOI);
        }

        @Test
        @DisplayName("une piece ajoutee a un dossier EN ATTENTE ne change rien")
        void dossierEnAttenteInchange() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.EN_ATTENTE)));
            when(pieces.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));

            StepVerifier.create(service.rattacherUnePiece(MOI,
                            new PieceJustificativeRequest(TypeDocumentBoutique.NIF, "doc-2")))
                    .verifyComplete();
            verify(boutiques, never()).save(any());
        }

        @Test
        @DisplayName("ne garde que l'identifiant du document, jamais le fichier")
        void seulementLIdentifiant() {
            when(boutiques.findByAuthUserId(MOI))
                    .thenReturn(Mono.just(existante(StatutBoutique.EN_ATTENTE)));
            when(pieces.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));

            service.rattacherUnePiece(MOI,
                    new PieceJustificativeRequest(TypeDocumentBoutique.RCCM, "doc-9")).block();

            var capture = ArgumentCaptor.forClass(BoutiqueDocument.class);
            verify(pieces).save(capture.capture());
            assertThat(capture.getValue().getDocumentId()).isEqualTo("doc-9");
            assertThat(capture.getValue().getType()).isEqualTo(TypeDocumentBoutique.RCCM);
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("La vitrine publique")
    class Vitrine {

        @Test
        @DisplayName("n'expose ni RCCM ni NIF")
        void sansDossierAdministratif() {
            Boutique approuvee = existante(StatutBoutique.APPROUVEE);
            when(boutiques.parIdentifiantSiApprouvee(approuvee.getId()))
                    .thenReturn(Mono.just(approuvee));

            StepVerifier.create(service.vitrine(approuvee.getId()))
                    .assertNext(reponse -> {
                        assertThat(reponse.rccm())
                                .withFailMessage("Le RCCM est expose sur la vitrine "
                                        + "publique : un acheteur n'a pas a lire le "
                                        + "dossier administratif d'un commercant.")
                                .isNull();
                        assertThat(reponse.nif()).isNull();
                        assertThat(reponse.motifDecision()).isNull();
                        assertThat(reponse.nom()).isEqualTo("Sankadi");
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("une boutique non approuvee est INTROUVABLE, pas interdite")
        void nonApprouveeIntrouvable() {
            UUID id = UUID.randomUUID();
            when(boutiques.parIdentifiantSiApprouvee(id)).thenReturn(Mono.empty());

            StepVerifier.create(service.vitrine(id))
                    .expectErrorSatisfies(erreur -> assertThat(erreur)
                            .isInstanceOf(MarketException.class)
                            .hasMessageContaining("404"))
                    .verify();
        }
    }

    @org.junit.jupiter.api.Nested
    @DisplayName("L'identite de vitrine refuse les liens dangereux")
    class VitrineLiens {

        private com.restart.market_service.dto.request.VitrineBoutiqueRequest avec(
                String siteWeb, String facebook, String instagram, String whatsapp, String videoUrl) {
            return new com.restart.market_service.dto.request.VitrineBoutiqueRequest(
                    "Mon histoire", siteWeb, facebook, instagram, whatsapp, videoUrl);
        }

        @Test
        @DisplayName("une video dont l'hote est maquille est refusee")
        void videoHoteMaquille() {
            // contains() naif passerait ; l'hote EXACT est evil.com.
            StepVerifier.create(service.mettreAJourVitrine(MOI,
                            avec(null, null, null, null, "https://evil.com/#youtube.com")))
                    .expectError(MarketException.class)
                    .verify();
        }

        @Test
        @DisplayName("un lien en schema javascript: est refuse")
        void schemaJavascript() {
            StepVerifier.create(service.mettreAJourVitrine(MOI,
                            avec("javascript:alert(1)", null, null, null, null)))
                    .expectError(MarketException.class)
                    .verify();
        }

        @Test
        @DisplayName("un faux hote Facebook est refuse")
        void fauxHoteReseau() {
            StepVerifier.create(service.mettreAJourVitrine(MOI,
                            avec(null, "https://facebook.com.evil.co/x", null, null, null)))
                    .expectError(MarketException.class)
                    .verify();
        }
    }
}
