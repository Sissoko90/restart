package com.restart.delivery_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.livraison.LivraisonTopics;
import com.restart.delivery_service.client.ClientNotification;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.entities.OutboxMessage;
import com.restart.delivery_service.entities.Preuve;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.TypePreuve;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.OutboxRepository;
import com.restart.delivery_service.repository.PreuveRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.ReactiveTransaction;
import org.springframework.transaction.ReactiveTransactionManager;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La preuve de remise (OTP), mise à l'épreuve sur ses deux garanties de sécurité.
 *
 * <h2>1. La portée (IDOR)</h2>
 *
 * Un livreur ne doit pouvoir agir que sur SA course. Démarrer, faire renvoyer le
 * code ou saisir l'OTP sur la mission d'un autre doit répondre 404 (ne pas même
 * révéler que la mission existe). Le contrôle vit dans {@code chargerEnPortee}.
 *
 * <h2>2. Le plafond anti-forçage</h2>
 *
 * Une tentative est RÉSERVÉE avant la comparaison du code, par une écriture qui
 * s'engage seule (hors transaction). Un code faux laisse donc la tentative
 * consommée : c'est ce qui empêche le forçage illimité. Ce test fige précisément
 * ce comportement — la régression qu'une revue de sécurité avait signalée.
 */
@DisplayName("PreuveService — portée (IDOR) et plafond anti-forçage de l'OTP")
class PreuveServiceTest {

    private static final int PLAFOND = 5;

    private LivraisonRepository livraisons;
    private PreuveRepository preuves;
    private LivreurRepository livreurs;
    private MachineDeLivraison machine;
    private ClientNotification notifications;
    private OutboxRepository outbox;
    private PreuveService service;

    private UUID deliveryId;
    private UUID livreurId;

    @BeforeEach
    void preparer() {
        livraisons = mock(LivraisonRepository.class);
        preuves = mock(PreuveRepository.class);
        livreurs = mock(LivreurRepository.class);
        machine = mock(MachineDeLivraison.class);
        notifications = mock(ClientNotification.class);
        outbox = mock(OutboxRepository.class);

        // Un gestionnaire de transaction « passe-plat » : la transaction ciblée du
        // chemin de succès (remiseTx) laisse simplement passer son contenu, sans
        // vraie base. Suffisant pour les tests unitaires (on vérifie les écritures,
        // pas l'atomicité réelle, qui est garantie par Spring en intégration).
        ReactiveTransactionManager txManager = mock(ReactiveTransactionManager.class);
        when(txManager.getReactiveTransaction(any()))
                .thenReturn(Mono.just(mock(ReactiveTransaction.class)));
        when(txManager.commit(any())).thenReturn(Mono.empty());
        when(txManager.rollback(any())).thenReturn(Mono.empty());

        // findAndRegisterModules() : même configuration qu'en production (JSR-310),
        // pour que l'horodatage Instant de l'événement soit sérialisable.
        service = new PreuveService(livraisons, preuves, livreurs, machine, notifications,
                outbox, new ObjectMapper().findAndRegisterModules(), txManager,
                6, 120, PLAFOND);

        deliveryId = UUID.randomUUID();
        livreurId = UUID.randomUUID();
    }

    /** L'empreinte SHA-256 hex d'un code, telle que la calcule le service. */
    private static String empreinte(String code) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Une mission EN_LIVRAISON affectée au livreur {@code livreurId}. */
    private Livraison missionEnLivraison() {
        Livraison m = new Livraison();
        m.setId(deliveryId);
        m.setStatut(StatutLivraison.EN_LIVRAISON);
        m.setLivreurId(livreurId);
        m.setReferenceUnique("DLV-TEST-1");
        return m;
    }

    private Livreur livreurDont(String authUserId) {
        Livreur l = new Livreur();
        l.setId(livreurId);
        l.setAuthUserId(authUserId);
        return l;
    }

    private Preuve preuveOuverteAvecHash(String hash) {
        Preuve p = new Preuve();
        p.setId(UUID.randomUUID());
        p.setDeliveryId(deliveryId);
        p.setType(TypePreuve.OTP);
        p.setCodeHash(hash);
        p.setValidee(false);
        p.setExpireLe(LocalDateTime.now().plusMinutes(30));
        return p;
    }

    private void assert404(Throwable e) {
        assertThat(e).isInstanceOf(DeliveryException.class);
        assertThat(((DeliveryException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Nested
    @DisplayName("La portée : un livreur non affecté ne voit rien (404)")
    class Portee {

        /** Le livreur affecté est "titulaire" ; "intrus" demande l'action. */
        private void missionAUnAutreLivreur() {
            when(livraisons.findById(eq(deliveryId))).thenReturn(Mono.just(missionEnLivraison()));
            when(livreurs.findById(eq(livreurId))).thenReturn(Mono.just(livreurDont("titulaire")));
        }

        @Test
        @DisplayName("démarrer la course d'un autre → 404")
        void demarrerHorsPortee() {
            missionAUnAutreLivreur();
            StepVerifier.create(service.demarrerLivraison(deliveryId, "intrus", RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
            verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("faire renvoyer le code d'un autre → 404")
        void renvoyerHorsPortee() {
            missionAUnAutreLivreur();
            StepVerifier.create(service.renvoyerCode(deliveryId, "intrus", RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
        }

        @Test
        @DisplayName("saisir l'OTP sur la course d'un autre → 404, et aucune tentative consommée")
        void remettreHorsPortee() {
            missionAUnAutreLivreur();
            StepVerifier.create(service.verifierEtRemettre(deliveryId, "123456", "intrus",
                            RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
            // On n'atteint même pas la preuve : pas de réservation de tentative.
            verify(preuves, never()).reserverTentative(any(), anyInt());
        }

        @Test
        @DisplayName("une mission non encore affectée → 404 (livreurId nul)")
        void missionNonAffectee() {
            Livraison sansLivreur = missionEnLivraison();
            sansLivreur.setLivreurId(null);
            when(livraisons.findById(eq(deliveryId))).thenReturn(Mono.just(sansLivreur));

            StepVerifier.create(service.demarrerLivraison(deliveryId, "intrus", RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
        }
    }

    @Nested
    @DisplayName("Le plafond : un code faux consomme une tentative")
    class Plafond {

        private void missionAuTitulaire() {
            when(livraisons.findById(eq(deliveryId))).thenReturn(Mono.just(missionEnLivraison()));
            when(livreurs.findById(eq(livreurId))).thenReturn(Mono.just(livreurDont("titulaire")));
        }

        /**
         * LE cœur du test : un code faux doit (1) RÉSERVER une tentative — l'appel
         * à {@code reserverTentative} prouve que l'incrément s'engage — et (2)
         * échouer en 422, sans faire avancer la mission ni valider la preuve.
         *
         * <p>C'est la régression qu'une revue de sécurité avait signalée : quand la
         * vérification était {@code @Transactional}, lever l'erreur annulait
         * l'incrément (rollback) et le forçage devenait illimité.
         */
        @Test
        @DisplayName("un code faux réserve la tentative PUIS refuse en 422")
        void codeFauxConsommeUneTentative() {
            missionAuTitulaire();
            when(preuves.findByDeliveryIdAndType(eq(deliveryId), eq(TypePreuve.OTP)))
                    .thenReturn(Mono.just(preuveOuverteAvecHash("empreinte-qui-ne-matche-pas")));
            // La réservation réussit (il reste des tentatives sous le plafond).
            when(preuves.reserverTentative(any(UUID.class), eq(PLAFOND))).thenReturn(Mono.just(1));

            StepVerifier.create(service.verifierEtRemettre(deliveryId, "000000", "titulaire",
                            RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> {
                        assertThat(e).isInstanceOf(DeliveryException.class);
                        assertThat(((DeliveryException) e).getStatusCode())
                                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    })
                    .verify();

            // La tentative a bien été réservée (l'incrément s'est engagé)...
            verify(preuves).reserverTentative(any(UUID.class), eq(PLAFOND));
            // ...et le code faux n'a NI fait avancer la mission NI validé la preuve.
            verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
            verify(preuves, never()).marquerValidee(any());
        }

        @Test
        @DisplayName("plafond atteint (réservation = 0) → verrou en 409")
        void plafondAtteintVerrouille() {
            missionAuTitulaire();
            when(preuves.findByDeliveryIdAndType(eq(deliveryId), eq(TypePreuve.OTP)))
                    .thenReturn(Mono.just(preuveOuverteAvecHash("peu-importe")));
            when(preuves.reserverTentative(any(UUID.class), eq(PLAFOND))).thenReturn(Mono.just(0));

            StepVerifier.create(service.verifierEtRemettre(deliveryId, "000000", "titulaire",
                            RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> {
                        assertThat(e).isInstanceOf(DeliveryException.class);
                        assertThat(((DeliveryException) e).getStatusCode())
                                .isEqualTo(HttpStatus.CONFLICT);
                    })
                    .verify();

            verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
        }
    }

    @Nested
    @DisplayName("La remise : un code juste avance la mission ET prévient la commande")
    class Remise {

        private final UUID commandeId = UUID.randomUUID();

        private Livraison missionAvecCommande(StatutLivraison statut) {
            Livraison m = missionEnLivraison();
            m.setStatut(statut);
            m.setCommandeId(commandeId);
            return m;
        }

        /**
         * Le cœur du pont retour : à la bonne saisie de l'OTP, la mission passe
         * {@code LIVREE} ET un événement est écrit dans l'OUTBOX pour faire avancer
         * la COMMANDE (c'est lui qui ouvrira la fenêtre de retour de l'acheteur).
         * On fige le topic, la clé de partition (identifiant de commande) et le
         * contenu (statut {@code LIVREE}).
         */
        @Test
        @DisplayName("code juste → mission LIVREE, preuve validée et outbox vers la commande")
        void codeJusteAvanceEtPublie() {
            when(livraisons.findById(eq(deliveryId)))
                    .thenReturn(Mono.just(missionAvecCommande(StatutLivraison.EN_LIVRAISON)));
            when(livreurs.findById(eq(livreurId))).thenReturn(Mono.just(livreurDont("titulaire")));
            when(preuves.findByDeliveryIdAndType(eq(deliveryId), eq(TypePreuve.OTP)))
                    .thenReturn(Mono.just(preuveOuverteAvecHash(empreinte("654321"))));
            when(preuves.reserverTentative(any(UUID.class), eq(PLAFOND))).thenReturn(Mono.just(1));
            when(machine.faireAvancer(any(), eq(StatutLivraison.LIVREE), any(), any(), any()))
                    .thenReturn(Mono.just(missionAvecCommande(StatutLivraison.LIVREE)));
            when(preuves.marquerValidee(any(UUID.class))).thenReturn(Mono.just(1));
            when(outbox.save(any(OutboxMessage.class)))
                    .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

            StepVerifier.create(service.verifierEtRemettre(deliveryId, "654321", "titulaire",
                            RoleDeTransition.LIVREUR))
                    .expectNextCount(1)
                    .verifyComplete();

            verify(machine).faireAvancer(any(), eq(StatutLivraison.LIVREE), any(), any(), any());
            verify(preuves).marquerValidee(any(UUID.class));

            ArgumentCaptor<OutboxMessage> capture = ArgumentCaptor.forClass(OutboxMessage.class);
            verify(outbox).save(capture.capture());
            OutboxMessage ecrit = capture.getValue();
            assertThat(ecrit.getTopic()).isEqualTo(LivraisonTopics.LIVRAISON_STATUT);
            assertThat(ecrit.getCle()).isEqualTo(commandeId.toString());
            assertThat(ecrit.getAggregateType()).isEqualTo("livraison");
            assertThat(ecrit.getPayload())
                    .contains(commandeId.toString())
                    .contains("LIVREE");
        }

        /**
         * Une mission SANS commande rattachée (cas limite) : la remise réussit, mais
         * on n'écrit RIEN dans l'outbox — il n'y a pas de commande à faire avancer.
         */
        @Test
        @DisplayName("mission sans commande → remise sans écriture outbox")
        void sansCommandeAucunePublication() {
            Livraison sansCommande = missionEnLivraison();
            sansCommande.setCommandeId(null);
            when(livraisons.findById(eq(deliveryId))).thenReturn(Mono.just(sansCommande));
            when(livreurs.findById(eq(livreurId))).thenReturn(Mono.just(livreurDont("titulaire")));
            when(preuves.findByDeliveryIdAndType(eq(deliveryId), eq(TypePreuve.OTP)))
                    .thenReturn(Mono.just(preuveOuverteAvecHash(empreinte("654321"))));
            when(preuves.reserverTentative(any(UUID.class), eq(PLAFOND))).thenReturn(Mono.just(1));
            Livraison livreeSansCommande = missionEnLivraison();
            livreeSansCommande.setStatut(StatutLivraison.LIVREE);
            livreeSansCommande.setCommandeId(null);
            when(machine.faireAvancer(any(), eq(StatutLivraison.LIVREE), any(), any(), any()))
                    .thenReturn(Mono.just(livreeSansCommande));
            when(preuves.marquerValidee(any(UUID.class))).thenReturn(Mono.just(1));

            StepVerifier.create(service.verifierEtRemettre(deliveryId, "654321", "titulaire",
                            RoleDeTransition.LIVREUR))
                    .expectNextCount(1)
                    .verifyComplete();

            verify(outbox, never()).save(any());
        }
    }
}
