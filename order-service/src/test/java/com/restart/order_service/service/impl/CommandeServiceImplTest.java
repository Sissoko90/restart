package com.restart.order_service.service.impl;

import com.restart.order_service.dto.request.PassageEnCaisseRequest;
import com.restart.order_service.client.ClientMarketStock;
import com.restart.order_service.entities.Commande;
import com.restart.order_service.entities.CommandeLigne;
import com.restart.order_service.entities.Panier;
import com.restart.order_service.entities.PanierLigne;
import com.restart.order_service.enums.CanalVente;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.enums.StatutPanier;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.exception.RefusExplique;
import com.restart.order_service.metrics.OrderMetrics;
import com.restart.order_service.repository.CommandeLigneRepository;
import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.repository.PanierLigneRepository;
import com.restart.order_service.repository.PanierRepository;
import com.restart.order_service.security.PorteeDeLAcheteur;
import com.restart.order_service.service.MachineDeCommande;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le passage en caisse et la vie d'une commande.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * L'ordre des operations — refuser AVANT de reserver quand le pays est
 * inconnu —, la decoupe par boutique, et surtout la COMPENSATION : le stock
 * est rendu quand l'ecriture echoue apres une reservation reussie, et l'echec
 * de la compensation est MESURE.
 */
@DisplayName("CommandeServiceImpl")
class CommandeServiceImplTest {

    private static final String ACHETEUR = "acheteur-1";
    private static final PorteeDeLAcheteur PORTEE =
            new PorteeDeLAcheteur(ACHETEUR, "ML", null, false);
    /**
     * Une adresse de livraison valable, pour les tests qui ne portent pas sur
     * elle.
     *
     * <p>Nommee et non reecrite a chaque appel : le passage en caisse l'exige
     * maintenant, et sept tests qui la recopient divergeraient au premier
     * champ ajoute.
     */
    private static final PassageEnCaisseRequest LIVRAISON = new PassageEnCaisseRequest(
            "Aminata Traore", "+223 76 54 32 10", "ACI 2000, rue 347",
            "Bamako", null, "ML", "En face de la mairie",
            // Le point de livraison est desormais obligatoire : sans lui, on ne
            // peut pas savoir si l'adresse est couverte (Bamako ici).
            12.6392, -8.0029, null);

    private static final PorteeDeLAcheteur SANS_PAYS =
            new PorteeDeLAcheteur(ACHETEUR, null, null, false);

    private CommandeRepository commandes;
    private CommandeLigneRepository lignesDeCommande;
    private PanierRepository paniers;
    private PanierLigneRepository lignesDePanier;
    private ClientMarketStock stock;
    private com.restart.order_service.client.ClientGeo geo;
    private com.restart.order_service.client.ClientPaiement paiements;
    private MachineDeCommande machine;
    private EmetteurCommandePayee emetteurCommandePayee;
    private OrderMetrics metriques;
    private SimpleMeterRegistry registre;
    private com.restart.order_service.service.ServiceDePromo promos;
    private CommandeServiceImpl service;

    private Panier panier;

    @BeforeEach
    void preparer() {
        commandes = mock(CommandeRepository.class);
        lignesDeCommande = mock(CommandeLigneRepository.class);
        paniers = mock(PanierRepository.class);
        lignesDePanier = mock(PanierLigneRepository.class);
        stock = mock(ClientMarketStock.class);
        geo = mock(com.restart.order_service.client.ClientGeo.class);
        // Par defaut geo dessert, frais 0 : les tests qui ne portent pas sur la
        // livraison gardent montantAPayer = articles - remise. Les tests de
        // livraison redefinissent cette reponse.
        when(geo.frais(any(), anyDouble(), anyDouble(), any(), any()))
                .thenReturn(Mono.just(new com.restart.order_service.client.ClientGeo.Frais(
                        true, 0L, "XOF", "FORFAIT", null)));
        paiements = mock(com.restart.order_service.client.ClientPaiement.class);
        machine = mock(MachineDeCommande.class);
        emetteurCommandePayee = mock(EmetteurCommandePayee.class);
        registre = new SimpleMeterRegistry();
        metriques = new OrderMetrics(registre);

        // Le panier se ferme desormais ATOMIQUEMENT au depart : par defaut le
        // verrou est accorde (1 ligne) et la reouverture reussit. Les tests qui
        // portent sur la concurrence redefinissent marquerEnTraitement.
        when(paniers.marquerEnTraitement(any())).thenReturn(Mono.just(1));
        when(paniers.rouvrir(any())).thenReturn(Mono.just(1));

        // Les paniers de test ne portent pas de code promo : resoudreRemise
        // court-circuite sans appeler le service de promo. Le mock satisfait le
        // constructeur ; les tests de restitution le pilotent explicitement.
        promos = mock(com.restart.order_service.service.ServiceDePromo.class);
        service = new CommandeServiceImpl(commandes, lignesDeCommande, paniers,
                lignesDePanier, stock, geo, paiements, machine, emetteurCommandePayee,
                metriques, promos, new BigDecimal("5.00"), 30L);

        panier = new Panier();
        panier.setId(UUID.randomUUID());
        panier.setAuthUserId(ACHETEUR);
        panier.setStatut(StatutPanier.OUVERT);
    }

    private PanierLigne lignePanier() {
        PanierLigne l = new PanierLigne();
        l.setId(UUID.randomUUID());
        l.setPanierId(panier.getId());
        l.setProduitId(UUID.randomUUID());
        l.setVarianteId(UUID.randomUUID());
        l.setQuantite(2);
        return l;
    }

    private ClientMarketStock.LigneReservee reservee(UUID boutiqueId, long prix, int quantite) {
        return new ClientMarketStock.LigneReservee(
                UUID.randomUUID(), UUID.randomUUID(), boutiqueId, "ML",
                "Bazin", "rouge", "M", "SKU", prix, "XOF", quantite,
                // Defaut : vente au detail, hors promotion.
                false, null, "DETAIL",
                // Position de la boutique (origine) : Bamako.
                12.6500, -8.0000);
    }

    /** Une ligne reservee dont on choisit l'etat de promotion et le canal. */
    private ClientMarketStock.LigneReservee reserveeDetaillee(
            long prix, boolean sousPromotion, Long prixReference, String canal) {
        return new ClientMarketStock.LigneReservee(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "ML",
                "Bazin", "rouge", "M", "SKU", prix, "XOF", 2,
                sousPromotion, prixReference, canal,
                // Position de la boutique (origine) : Bamako.
                12.6500, -8.0000);
    }

    /** Comme {@link #laBaseAccepteLesEcritures()}, mais garde la DERNIERE ligne ecrite. */
    private void laBaseAccepteEnCapturantLaLigne(
            java.util.concurrent.atomic.AtomicReference<CommandeLigne> capture) {
        when(commandes.save(any(Commande.class))).thenAnswer(appel -> {
            Commande c = appel.getArgument(0);
            if (c.getId() == null) {
                c.setId(UUID.randomUUID());
            }
            return Mono.just(c);
        });
        when(lignesDeCommande.save(any(CommandeLigne.class))).thenAnswer(appel -> {
            capture.set(appel.getArgument(0));
            return Mono.just(appel.getArgument(0));
        });
        when(machine.inscrireLaCreation(any(UUID.class), any())).thenReturn(Mono.empty());
        when(paniers.save(any(Panier.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
    }

    /** Le save() imite la base : il assigne un identifiant. */
    private void laBaseAccepteLesEcritures() {
        when(commandes.save(any(Commande.class))).thenAnswer(appel -> {
            Commande c = appel.getArgument(0);
            if (c.getId() == null) {
                c.setId(UUID.randomUUID());
            }
            return Mono.just(c);
        });
        when(lignesDeCommande.save(any(CommandeLigne.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
        when(machine.inscrireLaCreation(any(UUID.class), any())).thenReturn(Mono.empty());
        when(paniers.save(any(Panier.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
    }

    /**
     * La meme chose, en gardant la DERNIERE commande ecrite sous la main.
     *
     * <p>Plusieurs tests ont besoin de relire ce qui est parti en base, et non
     * seulement ce que le service rend : un champ peut etre pose sur la
     * reponse et jamais sur l'entite — c'est exactement la forme du defaut que
     * l'adresse de livraison vient de fermer.
     */
    private void laBaseAccepteLesEcrituresEnCapturant(
            java.util.concurrent.atomic.AtomicReference<Commande> capture) {
        when(commandes.save(any(Commande.class))).thenAnswer(appel -> {
            Commande c = appel.getArgument(0);
            if (c.getId() == null) {
                c.setId(UUID.randomUUID());
            }
            capture.set(c);
            return Mono.just(c);
        });
        when(lignesDeCommande.save(any(CommandeLigne.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
        when(machine.inscrireLaCreation(any(UUID.class), any())).thenReturn(Mono.empty());
        when(paniers.save(any(Panier.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
    }

    @Nested
    @DisplayName("L'ordre des operations")
    class OrdreDesOperations {

        /**
         * Le pays est verifie AVANT toute reservation. Refuser ici ne coute
         * rien ; refuser apres avoir reserve obligerait a compenser, avec le
         * risque que la compensation echoue a son tour.
         */
        @Test
        @DisplayName("un pays inconnu refuse AVANT de reserver quoi que ce soit")
        void paysInconnuRefuseAvantDeReserver() {
            StepVerifier.create(service.passerCommande(SANS_PAYS, LIVRAISON))
                    .expectErrorSatisfies(erreur -> assertThat(erreur)
                            .isInstanceOf(OrderException.class))
                    .verify();

            verify(stock, never()).reserver(any());
            verify(paniers, never()).ouvertDe(any());
        }

        @Test
        @DisplayName("un panier vide est refuse sans reserver")
        void panierVideRefuse() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.empty());

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .expectError(RefusExplique.class)
                    .verify();

            verify(stock, never()).reserver(any());
        }

        @Test
        @DisplayName("sans panier ouvert, 400 et aucune reservation")
        void sansPanierRefuse() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.empty());

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .expectError(RefusExplique.class)
                    .verify();

            verify(stock, never()).reserver(any());
        }
    }

    @Nested
    @DisplayName("L'adresse de livraison")
    class AdresseDeLivraison {

        /**
         * LE DEFAUT QUE CES TESTS FERMENT.
         *
         * <p>Une commande naissait sans adresse. La boutique recevait, par
         * {@code GET /orders/boutique/commandes}, l'identifiant de l'acheteur,
         * les articles et les montants — et aucun endroit ou envoyer le colis.
         *
         * <p>Rien n'echouait : 201 a la caisse, et la machine a etats
         * acceptait ensuite PREPAREE puis EXPEDIEE. Un colis « expedie » vers
         * nulle part. La place de marche ne pouvait pas livrer, et aucun test
         * ne pouvait le dire — parce qu'il n'y avait rien a verifier.
         */
        @Test
        @DisplayName("l'adresse est COPIEE sur la commande ecrite")
        void adresseCopiee() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));

            var ecrite = new java.util.concurrent.atomic.AtomicReference<Commande>();
            laBaseAccepteLesEcrituresEnCapturant(ecrite);

            service.passerCommande(PORTEE, LIVRAISON).block();

            Commande c = ecrite.get();
            assertThat(c).isNotNull();
            assertThat(c.getLivraisonDestinataire())
                    .withFailMessage("""
                            Le destinataire n'est pas arrive sur la commande. La \
                            boutique ne saura pas a QUI remettre le colis.""")
                    .isEqualTo("Aminata Traore");
            assertThat(c.getLivraisonTelephone())
                    .withFailMessage("""
                            Le telephone n'est pas arrive. Au Mali le livreur appelle : \
                            une adresse sans numero est une adresse qu'on ne trouve pas.""")
                    .isEqualTo("+223 76 54 32 10");
            assertThat(c.getLivraisonAdresse()).isEqualTo("ACI 2000, rue 347");
            assertThat(c.getLivraisonVille()).isEqualTo("Bamako");
            assertThat(c.getLivraisonInstructions())
                    .withFailMessage("""
                            Le repere n'est pas arrive. C'est souvent la SEULE chose \
                            qui permet de trouver.""")
                    .isEqualTo("En face de la mairie");
        }

        /**
         * Un panier de trois boutiques produit trois commandes, et les TROIS
         * portent la meme adresse.
         *
         * <p>Du point de vue de l'acheteur c'est un seul envoi ; du point de
         * vue du systeme, trois expediteurs. Si une seule des trois portait
         * l'adresse, deux boutiques sur trois ne pourraient pas livrer — et
         * laquelle dependrait de l'ordre de parcours d'une {@code HashMap}.
         */
        @Test
        @DisplayName("les commandes d'un meme panier portent TOUTES l'adresse")
        void memeAdressePourChaqueBoutique() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier(), lignePanier(), lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1),
                    reservee(UUID.randomUUID(), 20000L, 1),
                    reservee(UUID.randomUUID(), 30000L, 1))));
            laBaseAccepteLesEcritures();

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .assertNext(rendues -> {
                        assertThat(rendues).hasSize(3);
                        assertThat(rendues)
                                .withFailMessage("""
                                        Une des commandes du panier n'a pas l'adresse. \
                                        La boutique concernee ne pourra pas livrer, et \
                                        laquelle depend de l'ordre de parcours d'une \
                                        HashMap.""")
                                .allSatisfy(r -> {
                                    assertThat(r.livraisonAdresse()).isEqualTo("ACI 2000, rue 347");
                                    assertThat(r.livraisonVille()).isEqualTo("Bamako");
                                    assertThat(r.livraisonTelephone()).isNotBlank();
                                });
                    })
                    .verifyComplete();
        }

        /**
         * Sans pays de destination, celui de l'ACHETEUR.
         *
         * <p>C'est le cas de loin le plus frequent, et le deviner autrement
         * n'aurait aucun fondement. Laisser le champ nul ferait echouer
         * l'insertion sur la contrainte NOT NULL — au dernier ecran du
         * parcours, apres la reservation du stock.
         */
        @Test
        @DisplayName("le pays de livraison retombe sur celui de l'acheteur")
        void paysParDefaut() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));

            var ecrite = new java.util.concurrent.atomic.AtomicReference<Commande>();
            laBaseAccepteLesEcrituresEnCapturant(ecrite);

            var sansPays = new PassageEnCaisseRequest(
                    "Aminata Traore", "76543210", "ACI 2000", "Bamako", null, null, null,
                    12.6392, -8.0029, null);
            service.passerCommande(PORTEE, sansPays).block();

            assertThat(ecrite.get().getLivraisonPays())
                    .withFailMessage("""
                            Le pays de livraison est nul : l'insertion echouerait sur \
                            la contrainte NOT NULL, au dernier ecran du parcours et \
                            APRES la reservation du stock.""")
                    .isEqualTo("ML");
        }

        /**
         * La livraison d'un pays a un autre est REFUSEE pour l'instant.
         *
         * <p>Depuis que le frais de livraison est facture, livrer un colis d'une
         * boutique (ML) vers un autre pays (SN) suppose des frais, une
         * logistique et des delais internationaux qui n'existent pas encore :
         * c'est une fonctionnalite a venir. On refuse proprement plutot que
         * d'appliquer un tarif domestique qui serait faux.
         *
         * <p>Le refus survient AVANT toute ecriture : aucune commande n'est
         * creee, et le stock reserve sera rendu par la compensation.
         */
        @Test
        @DisplayName("livrer d'un pays a un autre est refuse (feature a venir)")
        void livraisonTransfrontaliereRefusee() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            // Boutique au Mali (pays "ML" porte par la ligne reservee).
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            when(stock.rendre(any())).thenReturn(Mono.just(1));
            laBaseAccepteLesEcritures();

            var versLeSenegal = new PassageEnCaisseRequest(
                    "Fatou Diop", "+221 77 123 45 67", "Sacre-Coeur 3",
                    "Dakar", "12000", "SN", null, 14.6937, -17.4441, null);

            StepVerifier.create(service.passerCommande(PORTEE, versLeSenegal))
                    .verifyError(com.restart.order_service.exception.RefusExplique.class);

            // Aucune commande ecrite : le refus precede l'ecriture.
            verify(commandes, never()).save(any(Commande.class));
        }

        /**
         * Un champ optionnel vide devient {@code null}.
         *
         * <p>Un formulaire envoie {@code ""} pour un champ non rempli, jamais
         * {@code null}. Sans normalisation, « pas de code postal » et « code
         * postal vide » seraient deux valeurs differentes en base, et
         * {@code codePostal != null} serait vrai sur une commande qui n'en a
         * pas — ce que tout affichage conditionnel lirait a l'envers.
         */
        @Test
        @DisplayName("un champ optionnel vide devient null, pas une chaine vide")
        void champVideNormalise() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));

            var ecrite = new java.util.concurrent.atomic.AtomicReference<Commande>();
            laBaseAccepteLesEcrituresEnCapturant(ecrite);

            var avecDesVides = new PassageEnCaisseRequest(
                    "  Aminata Traore  ", " 76543210 ", "  ACI 2000  ", " Bamako ",
                    "   ", "ML", "  ", 12.6392, -8.0029, null);
            service.passerCommande(PORTEE, avecDesVides).block();

            Commande c = ecrite.get();
            assertThat(c.getLivraisonCodePostal()).isNull();
            assertThat(c.getLivraisonInstructions()).isNull();
            // Et les champs obligatoires sont rognes : la contrainte SQL
            // refuse une chaine faite d'espaces, et un nom precede de deux
            // espaces s'imprime de travers sur une etiquette.
            assertThat(c.getLivraisonDestinataire()).isEqualTo("Aminata Traore");
            assertThat(c.getLivraisonVille()).isEqualTo("Bamako");
        }
    }

    @Nested
    @DisplayName("Le frais de livraison")
    class FraisDeLivraison {

        /**
         * Le frais calcule par geo est FIGE sur la commande et AJOUTE au net :
         * ce que l'acheteur paie = articles - remise + frais. Il est calcule
         * cote serveur, jamais repris du client.
         */
        @Test
        @DisplayName("le frais est fige sur la commande et ajoute au montant a payer")
        void fraisFactureEtAjoute() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            when(geo.frais(any(), anyDouble(), anyDouble(), any(), any()))
                    .thenReturn(Mono.just(new com.restart.order_service.client.ClientGeo.Frais(
                            true, 1500L, "XOF", "PAR_KM", new BigDecimal("3.20"))));

            var ecrite = new java.util.concurrent.atomic.AtomicReference<Commande>();
            laBaseAccepteLesEcrituresEnCapturant(ecrite);

            var rendues = service.passerCommande(PORTEE, LIVRAISON).block();

            assertThat(ecrite.get().getFraisLivraison())
                    .withFailMessage("Le frais n'est pas fige sur la commande en base.")
                    .isEqualTo(1500L);
            assertThat(rendues).hasSize(1);
            assertThat(rendues.get(0).fraisLivraison()).isEqualTo(1500L);
            assertThat(rendues.get(0).montantAPayer())
                    .withFailMessage("Le frais n'est pas ajoute au montant a payer.")
                    .isEqualTo(11500L);
        }

        /**
         * Une adresse hors de toute zone couverte -> REFUS. Ni commande, ni
         * paiement hors de la couverture (regle du patron). Le refus precede
         * l'ecriture : aucune commande n'est creee.
         */
        @Test
        @DisplayName("hors zone couverte : la commande est refusee")
        void horsZoneRefusee() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            when(stock.rendre(any())).thenReturn(Mono.just(1));
            when(geo.frais(any(), anyDouble(), anyDouble(), any(), any()))
                    .thenReturn(Mono.just(new com.restart.order_service.client.ClientGeo.Frais(
                            false, 0L, null, null, null)));
            laBaseAccepteLesEcritures();

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .verifyError(com.restart.order_service.exception.RefusExplique.class);

            verify(commandes, never()).save(any(Commande.class));
        }

        /**
         * geo indisponible et rien en cache (le client rend
         * dependanceIndisponible) -> REFUS, jamais un frais a zero silencieux.
         * Une panne de plusieurs jours suspend les ventes plutot que de brader
         * la livraison.
         */
        @Test
        @DisplayName("geo indisponible sans repli : la commande est refusee, pas facturee a zero")
        void geoIndisponibleRefuse() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            when(stock.rendre(any())).thenReturn(Mono.just(1));
            when(geo.frais(any(), anyDouble(), anyDouble(), any(), any()))
                    .thenReturn(Mono.error(com.restart.order_service.exception.OrderException
                            .dependanceIndisponible("geo-service")));
            laBaseAccepteLesEcritures();

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .verifyError(com.restart.order_service.exception.OrderException.class);

            verify(commandes, never()).save(any(Commande.class));
        }
    }

    @Nested
    @DisplayName("Une commande par boutique")
    class UneParBoutique {

        /**
         * Un panier de deux boutiques produit DEUX commandes. C'est la seule
         * decoupe qui permette un remboursement partiel rattachable a un
         * versement.
         */
        @Test
        @DisplayName("deux boutiques dans un panier produisent deux commandes")
        void deuxBoutiquesDeuxCommandes() {
            UUID boutiqueA = UUID.randomUUID();
            UUID boutiqueB = UUID.randomUUID();

            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier(), lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(boutiqueA, 10000L, 1),
                    reservee(boutiqueB, 20000L, 1))));
            laBaseAccepteLesEcritures();

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .assertNext(rendues -> assertThat(rendues)
                            .withFailMessage("""
                                    Un panier de deux boutiques n'a pas produit deux \
                                    commandes. Chaque boutique expedie, est payee et \
                                    subit un retour separement.""")
                            .hasSize(2))
                    .verifyComplete();
        }

        /**
         * Le panier passe a CONVERTI et ses lignes sont CONSERVEES : les
         * supprimer effacerait ce qui a produit les commandes.
         */
        @Test
        @DisplayName("le panier est converti, ses lignes conservees")
        void panierConvertiLignesConservees() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            laBaseAccepteLesEcritures();

            service.passerCommande(PORTEE, LIVRAISON).block();

            assertThat(panier.getStatut()).isEqualTo(StatutPanier.CONVERTI);
            verify(lignesDePanier, never()).deleteByPanierId(any());
        }

        /**
         * La commission est calculee et figee. 5 % de 10000 font 500, et la
         * decomposition boucle — sans quoi la contrainte
         * {@code commande_decomposition_boucle} refuserait l'insertion.
         */
        @Test
        @DisplayName("la commission est figee et la decomposition boucle")
        void commissionFigeeEtBouclee() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 5000L, 2))));

            java.util.concurrent.atomic.AtomicReference<Commande> ecrite =
                    new java.util.concurrent.atomic.AtomicReference<>();
            when(commandes.save(any(Commande.class))).thenAnswer(appel -> {
                Commande c = appel.getArgument(0);
                if (c.getId() == null) {
                    c.setId(UUID.randomUUID());
                }
                ecrite.set(c);
                return Mono.just(c);
            });
            when(lignesDeCommande.save(any(CommandeLigne.class)))
                    .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
            when(machine.inscrireLaCreation(any(UUID.class), any())).thenReturn(Mono.empty());
            when(paniers.save(any(Panier.class)))
                    .thenAnswer(appel -> Mono.just(appel.getArgument(0)));

            service.passerCommande(PORTEE, LIVRAISON).block();

            Commande c = ecrite.get();
            assertThat(c.getMontantArticles()).isEqualTo(10000L);
            assertThat(c.getCommissionMontant()).isEqualTo(500L);
            assertThat(c.getMontantDuALaBoutique()).isEqualTo(9500L);
            assertThat(c.getCommissionMontant() + c.getMontantDuALaBoutique())
                    .withFailMessage("La decomposition ne boucle pas : la contrainte "
                            + "commande_decomposition_boucle refuserait l'insertion.")
                    .isEqualTo(c.getMontantArticles());
            assertThat(c.getCommissionTauxPourcent())
                    .withFailMessage("Le taux n'est pas fige sur la commande : un "
                            + "changement de taux reecrirait le passe.")
                    .isEqualByComparingTo(new BigDecimal("5.00"));
            assertThat(c.getAPayerJusquAu())
                    .withFailMessage("Aucune echeance de paiement : le stock resterait "
                            + "bloque indefiniment.")
                    .isAfter(LocalDateTime.now());
        }

        /**
         * La commission est MASQUEE pour l'acheteur. Ce que Sankadi prend sur
         * une vente est une affaire entre Sankadi et la boutique, et le
         * masquage est fait dans le service — compter sur le client pour ne pas
         * afficher un champ qu'on lui envoie n'est pas une protection.
         */
        @Test
        @DisplayName("l'acheteur ne voit PAS la commission dans ses commandes")
        void commissionMasqueePourLAcheteur() {
            Commande c = new Commande();
            c.setId(UUID.randomUUID());
            c.setNumero("CMD-1");
            c.setStatut(StatutCommande.PAYEE);
            c.setMontantArticles(10000L);
            c.setCommissionMontant(500L);
            c.setMontantDuALaBoutique(9500L);
            c.setBoutiqueId(UUID.randomUUID());

            when(commandes.findByAuthUserIdOrderByCreatedAtDesc(ACHETEUR))
                    .thenReturn(Flux.just(c));
            when(lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(c.getId()))
                    .thenReturn(Flux.empty());

            StepVerifier.create(service.mesCommandes(PORTEE))
                    .assertNext(rendue -> {
                        assertThat(rendue.montantArticles()).isEqualTo(10000L);
                        assertThat(rendue.commissionMontant())
                                .withFailMessage("""
                                        La commission est envoyee a l'acheteur.

                                        Ce que Sankadi prend sur une vente est une \
                                        affaire entre Sankadi et la boutique.""")
                                .isNull();
                        assertThat(rendue.montantDuALaBoutique()).isNull();
                    })
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("La compensation")
    class Compensation {

        /**
         * <h3>LE test de ce fichier</h3>
         *
         * L'ecriture echoue APRES une reservation reussie : le stock doit etre
         * rendu, et l'erreur d'origine propagee. Sans la restitution, du stock
         * reste bloque pour une commande qui n'existe pas.
         */
        @Test
        @DisplayName("une ecriture echouee apres reservation REND le stock")
        void ecritureEchoueeRendLeStock() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            // L'ecriture echoue.
            when(commandes.save(any(Commande.class)))
                    .thenReturn(Mono.error(new IllegalStateException("base indisponible")));
            when(stock.rendre(any())).thenReturn(Mono.just(1));

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .expectErrorSatisfies(erreur -> assertThat(erreur)
                            .withFailMessage("""
                                    L'erreur d'origine n'est pas propagee.

                                    L'acheteur n'a pas de commande : lui rendre un \
                                    succes serait un mensonge.""")
                            .isInstanceOf(IllegalStateException.class))
                    .verify();

            verify(stock).rendre(any());
        }

        /**
         * La compensation echoue a son tour : du stock reste retenu sans
         * commande. C'est la LIMITE CONNUE du modele a deux bases, et elle doit
         * etre COMPTEE — sinon elle est invisible et introuvable sans
         * inventaire.
         */
        @Test
        @DisplayName("une compensation echouee est COMPTEE, et l'erreur d'origine propagee")
        void compensationEchoueeEstComptee() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            when(commandes.save(any(Commande.class)))
                    .thenReturn(Mono.error(new IllegalStateException("base indisponible")));
            when(stock.rendre(any()))
                    .thenReturn(Mono.error(new IllegalStateException("market injoignable")));

            double avant = compteur(OrderMetrics.COMPENSATIONS_ECHOUEES);

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .expectErrorSatisfies(erreur -> assertThat(erreur)
                            .withFailMessage("L'echec de compensation a masque l'erreur "
                                    + "d'origine : l'appelant ne saurait pas pourquoi "
                                    + "sa commande a echoue.")
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("base indisponible"))
                    .verify();

            assertThat(compteur(OrderMetrics.COMPENSATIONS_ECHOUEES))
                    .withFailMessage("""
                            La compensation echouee n'est PAS comptee.

                            Du stock reste retenu sans commande, invisible et \
                            introuvable sans inventaire. L'alerte \
                            CompensationDeStockEchouee ne partirait jamais.""")
                    .isEqualTo(avant + 1);
        }

        /**
         * Une reservation REFUSEE n'a rien pris : il ne faut surtout pas rendre
         * du stock jamais reserve, cela le CREERAIT.
         */
        @Test
        @DisplayName("une reservation refusee ne declenche AUCUNE restitution")
        void reservationRefuseeNeRendRien() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any()))
                    .thenReturn(Mono.error(OrderException.stockIndisponible()));

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .expectError(OrderException.class)
                    .verify();

            verify(stock, never()).rendre(any());
        }
    }

    @Nested
    @DisplayName("L'annulation par l'acheteur")
    class AnnulationAcheteur {

        /**
         * L'acheteur n'annule que tant que rien n'est encaisse. Au-dela, c'est
         * a Sankadi d'arbitrer : la boutique a peut-etre deja prepare le colis,
         * et le remboursement engage de l'argent.
         */
        @Test
        @DisplayName("une commande PAYEE ne s'annule plus, avec un motif en clair")
        void commandePayeeNeSAnnulePlus() {
            Commande payee = new Commande();
            payee.setId(UUID.randomUUID());
            payee.setAuthUserId(ACHETEUR);
            payee.setStatut(StatutCommande.PAYEE);

            when(commandes.findById(any(UUID.class))).thenReturn(Mono.just(payee));

            StepVerifier.create(service.annulerParLAcheteur(PORTEE, payee.getId(), "non"))
                    .expectErrorSatisfies(erreur -> {
                        assertThat(erreur).isInstanceOf(RefusExplique.class);
                        assertThat(((RefusExplique) erreur).getStatusCode())
                                .isEqualTo(HttpStatus.CONFLICT);
                        assertThat(erreur.getMessage())
                                .withFailMessage("Le refus ne dirige pas vers la demande "
                                        + "de retour : l'acheteur ira au support.")
                                .contains("retour");
                    })
                    .verify();

            verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
        }

        /**
         * La commande d'un AUTRE rend 404. Un 403 confirmerait qu'elle existe.
         */
        @Test
        @DisplayName("annuler la commande d'un autre rend 404")
        void commandeDUnAutreRend404() {
            Commande pasLaMienne = new Commande();
            pasLaMienne.setId(UUID.randomUUID());
            pasLaMienne.setAuthUserId("quelqu-un-dautre");
            pasLaMienne.setStatut(StatutCommande.A_PAYER);

            when(commandes.findById(any(UUID.class))).thenReturn(Mono.just(pasLaMienne));

            StepVerifier.create(service.annulerParLAcheteur(PORTEE, pasLaMienne.getId(), null))
                    .expectErrorSatisfies(erreur -> assertThat(
                                    ((OrderException) erreur).getStatusCode())
                            .isEqualTo(HttpStatus.NOT_FOUND))
                    .verify();
        }
    }

    @Nested
    @DisplayName("Les transitions pilotees")
    class TransitionsPilotees {

        /**
         * Une annulation administrative passe par le chemin qui REND LE STOCK.
         * Sans ce detour, le stock resterait retenu — et ce serait d'autant
         * plus invisible que l'operation aurait l'air d'avoir reussi.
         */
        @Test
        @DisplayName("une annulation administrative rend le stock")
        void annulationAdministrativeRendLeStock() {
            Commande c = new Commande();
            c.setId(UUID.randomUUID());
            c.setNumero("CMD-9");
            c.setStatut(StatutCommande.A_PAYER);
            // Les trois montants sont NOT NULL en base, et la contrainte
            // commande_decomposition_boucle exige qu'ils s'additionnent.
            c.setMontantArticles(10000L);
            c.setCommissionMontant(500L);
            c.setMontantDuALaBoutique(9500L);
            c.setDevise("XOF");

            // Le prix et le montant sont NOT NULL en base : un fixture sans
            // eux decrit une ligne qui ne peut pas exister.
            CommandeLigne l = new CommandeLigne();
            l.setVarianteId(UUID.randomUUID());
            l.setProduitId(UUID.randomUUID());
            l.setNomProduit("Bazin");
            l.setPrixUnitaire(5000L);
            l.setQuantite(2);
            l.setMontantLigne(10000L);

            when(commandes.findById(any(UUID.class))).thenReturn(Mono.just(c));
            when(machine.faireAvancer(any(), any(), any(), any(), any()))
                    .thenReturn(Mono.just(c));
            when(commandes.save(any(Commande.class))).thenReturn(Mono.just(c));
            when(lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(c.getId()))
                    .thenReturn(Flux.just(l));
            when(stock.rendre(any())).thenReturn(Mono.just(1));

            service.fairePasserA(c.getId(), StatutCommande.ANNULEE, "agent",
                    RoleDeTransition.ADMIN, "boutique suspendue").block();

            verify(stock)
                    .rendre(any());
        }

        /**
         * Un echec de restitution ne fait PAS echouer l'annulation. L'acheteur
         * a droit a son annulation ; le stock non rendu est un probleme de
         * boutique, mesure et journalise, pas un motif de refuser.
         */
        @Test
        @DisplayName("un echec de restitution n'empeche pas l'annulation")
        void echecDeRestitutionNEmpechePasLAnnulation() {
            Commande c = new Commande();
            c.setId(UUID.randomUUID());
            c.setNumero("CMD-10");
            c.setStatut(StatutCommande.A_PAYER);
            // Les trois montants sont NOT NULL en base, et la contrainte
            // commande_decomposition_boucle exige qu'ils s'additionnent.
            c.setMontantArticles(10000L);
            c.setCommissionMontant(500L);
            c.setMontantDuALaBoutique(9500L);
            c.setDevise("XOF");

            CommandeLigne l = new CommandeLigne();
            l.setVarianteId(UUID.randomUUID());
            l.setProduitId(UUID.randomUUID());
            l.setNomProduit("Bazin");
            l.setPrixUnitaire(5000L);
            l.setQuantite(1);
            l.setMontantLigne(5000L);

            when(commandes.findById(any(UUID.class))).thenReturn(Mono.just(c));
            when(machine.faireAvancer(any(), any(), any(), any(), any()))
                    .thenReturn(Mono.just(c));
            when(commandes.save(any(Commande.class))).thenReturn(Mono.just(c));
            when(lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(c.getId()))
                    .thenReturn(Flux.just(l));
            when(stock.rendre(any()))
                    .thenReturn(Mono.error(new IllegalStateException("injoignable")));

            double avant = compteur(OrderMetrics.COMPENSATIONS_ECHOUEES);

            StepVerifier.create(service.fairePasserA(c.getId(), StatutCommande.ANNULEE,
                            "agent", RoleDeTransition.ADMIN, "motif"))
                    .assertNext(rendue -> assertThat(rendue).isNotNull())
                    .verifyComplete();

            assertThat(compteur(OrderMetrics.COMPENSATIONS_ECHOUEES))
                    .withFailMessage("Le stock non rendu n'est pas compte : il serait "
                            + "perdu pour la boutique sans que rien ne le dise.")
                    .isEqualTo(avant + 1);
        }
    }

    @Nested
    @DisplayName("Promotion et canal figes sur la ligne")
    class PromotionEtCanal {

        /**
         * CE QUE CES TESTS FERMENT.
         *
         * <p>« Cette vente etait-elle sous promotion ? par quel canal ? » ne se
         * relit pas plus tard sur la variante, qui aura change. On le fige donc
         * sur la ligne au moment de l'achat, depuis ce que market-service a
         * decide. Un champ pose sur la reponse mais jamais sur l'entite — la
         * forme de defaut deja connue — passerait inapercu sans capturer la
         * ligne REELLEMENT ecrite.
         */
        @Test
        @DisplayName("promo et canal gros sont COPIES sur la ligne ecrite")
        void promoEtCanalCopies() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reserveeDetaillee(8000L, true, 10000L, "GROS"))));

            var ligneEcrite = new java.util.concurrent.atomic.AtomicReference<CommandeLigne>();
            laBaseAccepteEnCapturantLaLigne(ligneEcrite);

            service.passerCommande(PORTEE, LIVRAISON).block();

            CommandeLigne l = ligneEcrite.get();
            assertThat(l).isNotNull();
            assertThat(l.isSousPromotion())
                    .withFailMessage("La ligne n'est pas marquee sous promotion : "
                            + "la vente promo serait indistinguable d'une vente plein tarif.")
                    .isTrue();
            assertThat(l.getPrixReference()).isEqualTo(10000L);
            assertThat(l.getCanal())
                    .withFailMessage("Le canal n'est pas fige : la ventilation "
                            + "detail/gros serait fausse.")
                    .isEqualTo(CanalVente.GROS);
        }

        /**
         * Un canal absent (reponse d'un market-service non encore mis a jour)
         * retombe sur DETAIL, et la ligne n'est pas sous promotion. Une vente ne
         * doit jamais echouer parce que market n'a pas encore le champ.
         */
        @Test
        @DisplayName("canal absent -> DETAIL, hors promotion")
        void canalAbsentRetombeSurDetail() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reserveeDetaillee(10000L, false, null, null))));

            var ligneEcrite = new java.util.concurrent.atomic.AtomicReference<CommandeLigne>();
            laBaseAccepteEnCapturantLaLigne(ligneEcrite);

            service.passerCommande(PORTEE, LIVRAISON).block();

            CommandeLigne l = ligneEcrite.get();
            assertThat(l).isNotNull();
            assertThat(l.getCanal()).isEqualTo(CanalVente.DETAIL);
            assertThat(l.isSousPromotion()).isFalse();
            assertThat(l.getPrixReference()).isNull();
        }
    }

    @Nested
    @DisplayName("Un vendeur n'achete pas chez lui")
    class AchatChezSoi {

        /**
         * Rien cote serveur n'empechait un vendeur d'acheter ses propres
         * articles — seul le frontend le bloquait, et un appel direct a la
         * passerelle le contournait. On refuse desormais, et le stock reserve
         * avant le refus est rendu par la compensation.
         */
        @Test
        @DisplayName("commander un article de SA boutique est refuse (400), stock rendu")
        void achatDeSesPropresArticlesRefuse() {
            UUID maBoutique = UUID.randomUUID();
            PorteeDeLAcheteur vendeur = new PorteeDeLAcheteur(ACHETEUR, "ML", maBoutique, true);

            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(maBoutique, 10000L, 1))));
            when(stock.rendre(any())).thenReturn(Mono.just(1));

            StepVerifier.create(service.passerCommande(vendeur, LIVRAISON))
                    .expectErrorSatisfies(erreur -> {
                        assertThat(erreur)
                                .withFailMessage("""
                                        Un vendeur a pu commander ses propres articles.
                                        """)
                                .isInstanceOf(RefusExplique.class);
                        assertThat(((RefusExplique) erreur).getStatusCode())
                                .withFailMessage("Le refus doit etre un 400, pas une 500.")
                                .isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(erreur.getMessage()).contains("propre boutique");
                    })
                    .verify();

            verify(stock)
                    .rendre(any());
            verify(paniers).rouvrir(any());
        }

        /** Un simple acheteur (sans boutique) n'est jamais concerne par ce refus. */
        @Test
        @DisplayName("un acheteur SANS boutique n'est jamais bloque")
        void acheteurSansBoutiquePasse() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            laBaseAccepteLesEcritures();

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .assertNext(rendues -> assertThat(rendues).hasSize(1))
                    .verifyComplete();
        }

        /** Un vendeur peut acheter chez une AUTRE boutique : seule la sienne est fermee. */
        @Test
        @DisplayName("un vendeur achete chez une autre boutique sans souci")
        void vendeurAcheteAilleurs() {
            PorteeDeLAcheteur vendeur =
                    new PorteeDeLAcheteur(ACHETEUR, "ML", UUID.randomUUID(), true);

            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            laBaseAccepteLesEcritures();

            StepVerifier.create(service.passerCommande(vendeur, LIVRAISON))
                    .assertNext(rendues -> assertThat(rendues).hasSize(1))
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("Le panier se ferme atomiquement au depart")
    class FermetureAtomique {

        /**
         * Deux POST /orders/commandes concurrents : le second trouve le panier
         * deja EN_COURS (zero ligne verrouillee) et doit etre refuse, SANS
         * reserver de stock et sans rouvrir un panier qu'il n'a pas ferme.
         */
        @Test
        @DisplayName("un panier deja en traitement (course) est refuse sans reserver")
        void panierDejaEnTraitementRefuse() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(paniers.marquerEnTraitement(panier.getId())).thenReturn(Mono.just(0));

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .expectErrorSatisfies(erreur -> {
                        assertThat(erreur).isInstanceOf(RefusExplique.class);
                        assertThat(((RefusExplique) erreur).getStatusCode())
                                .isEqualTo(HttpStatus.CONFLICT);
                        assertThat(erreur.getMessage()).contains("en cours de traitement");
                    })
                    .verify();

            verify(stock, never()).reserver(any());
            verify(paniers, never()).rouvrir(any());
        }

        /**
         * Le verrou est pose AVANT la reservation : c'est tout l'interet du
         * correctif. Le poser apres (comme avant) laissait deux passages
         * reserver et commander en parallele.
         */
        @Test
        @DisplayName("le panier est verrouille AVANT la reservation")
        void verrouPoseAvantReservation() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            laBaseAccepteLesEcritures();

            service.passerCommande(PORTEE, LIVRAISON).block();

            var ordre = inOrder(paniers, stock);
            ordre.verify(paniers).marquerEnTraitement(panier.getId());
            ordre.verify(stock).reserver(any());
        }

        /** Un echec posterieur au verrou ramene le panier a OUVERT (compensation). */
        @Test
        @DisplayName("un echec apres le verrou ramene le panier a OUVERT")
        void echecRouvreLePanier() {
            when(paniers.ouvertDe(ACHETEUR)).thenReturn(Mono.just(panier));
            when(lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId()))
                    .thenReturn(Flux.just(lignePanier()));
            when(stock.reserver(any())).thenReturn(Mono.just(List.of(
                    reservee(UUID.randomUUID(), 10000L, 1))));
            when(commandes.save(any(Commande.class)))
                    .thenReturn(Mono.error(new IllegalStateException("base indisponible")));
            when(stock.rendre(any())).thenReturn(Mono.just(1));

            StepVerifier.create(service.passerCommande(PORTEE, LIVRAISON))
                    .expectError(IllegalStateException.class)
                    .verify();

            verify(paniers).rouvrir(panier.getId());
        }
    }

    @Nested
    @DisplayName("La restitution du code promo")
    class RestitutionPromo {

        private Commande commandeAvecCode(String code) {
            Commande c = new Commande();
            c.setId(UUID.randomUUID());
            c.setNumero("CMD-PROMO");
            c.setAuthUserId(ACHETEUR);
            c.setStatut(StatutCommande.A_PAYER);
            // NOT NULL en base, et la decomposition doit boucler.
            c.setMontantArticles(10000L);
            c.setCommissionMontant(500L);
            c.setMontantDuALaBoutique(9500L);
            c.setDevise("XOF");
            c.setCodePromo(code);
            return c;
        }

        /**
         * L'usage a ete consomme au passage en caisse ; une commande annulee ne
         * doit pas le retenir, sinon un code a plafond se bloque de lui-meme sur
         * des ventes qui n'ont pas eu lieu.
         */
        @Test
        @DisplayName("annuler la DERNIERE commande remisee du passage restitue l'usage")
        void annulationDerniereRestitueLUsage() {
            Commande c = commandeAvecCode("RESTART");
            c.setPassageId(UUID.randomUUID());

            when(commandes.findById(any(UUID.class))).thenReturn(Mono.just(c));
            when(machine.faireAvancer(any(), any(), any(), any(), any())).thenReturn(Mono.just(c));
            when(commandes.save(any(Commande.class))).thenReturn(Mono.just(c));
            when(lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(c.getId()))
                    .thenReturn(Flux.empty());
            when(stock.rendre(any())).thenReturn(Mono.just(1));
            // Aucune autre commande remisee active du passage : c'etait la derniere.
            when(commandes.compterRemiseesActivesDuPassage(any())).thenReturn(Mono.just(0L));
            when(promos.restituerUnUsage("RESTART")).thenReturn(Mono.empty());

            service.annulerParLAcheteur(PORTEE, c.getId(), "change d'avis").block();

            verify(promos).restituerUnUsage("RESTART");
        }

        /**
         * Le coeur du correctif : annuler UNE commande remisee d'un passage qui
         * en compte d'autres encore actives NE restitue PAS l'usage. Sinon un
         * acheteur annulerait une sous-commande en gardant les autres remisees,
         * liberant l'usage tout en profitant encore de la remise — un
         * contournement du plafond du code.
         */
        @Test
        @DisplayName("annuler une commande d'un passage ou d'autres restent remisees ne restitue PAS")
        void annulationNonDerniereNeRestituePas() {
            Commande c = commandeAvecCode("RESTART");
            c.setPassageId(UUID.randomUUID());

            when(commandes.findById(any(UUID.class))).thenReturn(Mono.just(c));
            when(machine.faireAvancer(any(), any(), any(), any(), any())).thenReturn(Mono.just(c));
            when(commandes.save(any(Commande.class))).thenReturn(Mono.just(c));
            when(lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(c.getId()))
                    .thenReturn(Flux.empty());
            when(stock.rendre(any())).thenReturn(Mono.just(1));
            // Une autre commande remisee du meme passage reste active.
            when(commandes.compterRemiseesActivesDuPassage(any())).thenReturn(Mono.just(1L));

            service.annulerParLAcheteur(PORTEE, c.getId(), "une boutique sur deux").block();

            verify(promos, never()).restituerUnUsage(any());
        }

        /** Une commande sans code n'a aucun usage a rendre : on n'appelle rien. */
        @Test
        @DisplayName("annuler une commande SANS code ne restitue rien")
        void annulationSansCodeNeRestitueRien() {
            Commande c = commandeAvecCode(null);

            when(commandes.findById(any(UUID.class))).thenReturn(Mono.just(c));
            when(machine.faireAvancer(any(), any(), any(), any(), any())).thenReturn(Mono.just(c));
            when(commandes.save(any(Commande.class))).thenReturn(Mono.just(c));
            when(lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(c.getId()))
                    .thenReturn(Flux.empty());
            when(stock.rendre(any())).thenReturn(Mono.just(1));

            service.annulerParLAcheteur(PORTEE, c.getId(), null).block();

            verify(promos, never()).restituerUnUsage(any());
        }
    }

    private double compteur(String nom) {
        var c = registre.find(nom).counter();
        return c == null ? 0d : c.count();
    }
}
