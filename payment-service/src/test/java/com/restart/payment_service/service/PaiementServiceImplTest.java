package com.restart.payment_service.service;

import com.restart.payment_service.dto.request.InitierPaiementRequest;
import com.restart.payment_service.dto.request.NotificationOrangeRequest;
import com.restart.payment_service.entity.Payment;
import com.restart.payment_service.entity.PaymentProvider;
import com.restart.payment_service.enums.CodeErreurPaiement;
import com.restart.payment_service.enums.CodeFournisseur;
import com.restart.payment_service.enums.StatutPaiement;
import com.restart.payment_service.exception.PaiementException;
import com.restart.payment_service.exception.ReferenceUniqueDejaVueException;
import com.restart.payment_service.repository.PaymentProviderRepository;
import com.restart.payment_service.repository.PaymentRepository;
import com.restart.payment_service.service.fournisseur.IFournisseurDePaiement;
import com.restart.payment_service.service.fournisseur.SelecteurDeFournisseur;
import com.restart.payment_service.service.impl.PaiementServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'orchestration du paiement : initiation, webhook, consultation.
 *
 * <h2>Les invariants que ces tests protègent</h2>
 * <ul>
 *   <li>le statut n'est JAMAIS conclu sur le corps d'un webhook — on reconfirme ;</li>
 *   <li>un paiement déjà terminal n'est jamais retouché (idempotence) ;</li>
 *   <li>un paiement d'autrui est introuvable (pas de fuite) ;</li>
 *   <li>un order_id déjà vu (1204) est régénéré puis réessayé UNE fois.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("payment-service - l'orchestration du paiement")
class PaiementServiceImplTest {

    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private PaymentProviderRepository providerRepository;
    @Mock
    private SelecteurDeFournisseur selecteur;
    @Mock
    private ConfigurationSecretsFournisseurs secrets;
    @Mock
    private IFournisseurDePaiement orange;
    @Mock
    private com.restart.payment_service.service.PublicateurDeStatutPaiement publicateurDeStatut;

    @InjectMocks
    private PaiementServiceImpl service;

    private PaymentProvider politiqueOrange;

    @BeforeEach
    void preparer() {
        // L'émission du statut terminal est best-effort et branchée sur
        // onStatutTerminal : par défaut, elle réussit sans effet. Permissif, car
        // seuls les tests qui atteignent un statut terminal (reconfirmation
        // réussie) y passent ; les autres ne la déclenchent pas.
        org.mockito.Mockito.lenient()
                .when(publicateurDeStatut.publier(org.mockito.ArgumentMatchers.any()))
                .thenReturn(reactor.core.publisher.Mono.empty());

        politiqueOrange = PaymentProvider.builder()
                .code(CodeFournisseur.ORANGE_MONEY.name())
                .libelle("Orange Money")
                .actif(true)
                .defaut(true)
                .ordre(1)
                .devise("XOF")
                .montantMin(BigDecimal.valueOf(100))
                .montantMax(BigDecimal.valueOf(1_000_000))
                .build();
    }

    private InitierPaiementRequest demande(BigDecimal montant, CodeFournisseur provider) {
        return new InitierPaiementRequest("CMD-1", "user-1", montant, "XOF", provider, "fr");
    }

    // ==================================================================
    @Nested
    @DisplayName("Initiation")
    class Initiation {

        @Test
        @DisplayName("sans fournisseur demandé, le défaut est choisi, le paiement est persisté et l'URL renvoyée")
        void initierAvecDefaut() {
            when(providerRepository.findByDefautTrue()).thenReturn(Mono.just(politiqueOrange));
            when(secrets.estConfigure(CodeFournisseur.ORANGE_MONEY)).thenReturn(true);
            when(selecteur.pour(CodeFournisseur.ORANGE_MONEY)).thenReturn(orange);
            when(orange.initier(any())).thenAnswer(i -> {
                Payment p = i.getArgument(0);
                p.setPaymentUrl("http://pay/x");
                p.setStatut(StatutPaiement.INITIEE.name());
                return Mono.just(p);
            });
            when(paymentRepository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));

            StepVerifier.create(service.initier(demande(BigDecimal.valueOf(5000), null)))
                    .assertNext(r -> {
                        assertThat(r.paymentUrl()).isEqualTo("http://pay/x");
                        assertThat(r.statut()).isEqualTo(StatutPaiement.INITIEE.name());
                        assertThat(r.paymentId()).isNotNull();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("un montant sous le minimum est refusé (MONTANT_HORS_BORNES), rien n'est persisté")
        void montantSousMinimumRefuse() {
            when(providerRepository.findByDefautTrue()).thenReturn(Mono.just(politiqueOrange));
            when(secrets.estConfigure(CodeFournisseur.ORANGE_MONEY)).thenReturn(true);

            StepVerifier.create(service.initier(demande(BigDecimal.valueOf(10), null)))
                    .expectErrorSatisfies(e -> assertThat(((PaiementException) e).getCode())
                            .isEqualTo(CodeErreurPaiement.MONTANT_HORS_BORNES))
                    .verify();

            verify(paymentRepository, never()).save(any());
        }

        @Test
        @DisplayName("un fournisseur demandé mais inactif est refusé (FOURNISSEUR_INACTIF)")
        void fournisseurDemandeInactif() {
            politiqueOrange.setActif(false);
            when(providerRepository.findById(CodeFournisseur.ORANGE_MONEY.name()))
                    .thenReturn(Mono.just(politiqueOrange));

            StepVerifier.create(service.initier(
                            demande(BigDecimal.valueOf(5000), CodeFournisseur.ORANGE_MONEY)))
                    .expectErrorSatisfies(e -> assertThat(((PaiementException) e).getCode())
                            .isEqualTo(CodeErreurPaiement.FOURNISSEUR_INACTIF))
                    .verify();
        }

        @Test
        @DisplayName("un fournisseur actif mais aux secrets absents est refusé (FOURNISSEUR_INACTIF)")
        void secretsAbsentsRefuses() {
            when(providerRepository.findByDefautTrue()).thenReturn(Mono.just(politiqueOrange));
            when(secrets.estConfigure(CodeFournisseur.ORANGE_MONEY)).thenReturn(false);

            StepVerifier.create(service.initier(demande(BigDecimal.valueOf(5000), null)))
                    .expectErrorSatisfies(e -> assertThat(((PaiementException) e).getCode())
                            .isEqualTo(CodeErreurPaiement.FOURNISSEUR_INACTIF))
                    .verify();
        }

        @Test
        @DisplayName("un order_id déjà vu (1204) est régénéré puis réessayé une fois, et réussit")
        void reessaiApres1204() {
            when(providerRepository.findByDefautTrue()).thenReturn(Mono.just(politiqueOrange));
            when(secrets.estConfigure(CodeFournisseur.ORANGE_MONEY)).thenReturn(true);
            when(selecteur.pour(CodeFournisseur.ORANGE_MONEY)).thenReturn(orange);
            when(orange.initier(any()))
                    .thenReturn(Mono.error(new ReferenceUniqueDejaVueException("1204")))
                    .thenAnswer(i -> {
                        Payment p = i.getArgument(0);
                        p.setPaymentUrl("http://pay/ok");
                        return Mono.just(p);
                    });
            when(paymentRepository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));

            StepVerifier.create(service.initier(demande(BigDecimal.valueOf(5000), null)))
                    .assertNext(r -> assertThat(r.paymentUrl()).isEqualTo("http://pay/ok"))
                    .verifyComplete();

            verify(orange, org.mockito.Mockito.times(2)).initier(any());
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Notification (webhook)")
    class Notification {

        private Payment enAttente(String notifToken) {
            return Payment.builder()
                    .id(UUID.randomUUID())
                    .commandeId("CMD-1")
                    .utilisateurId("user-1")
                    .provider(CodeFournisseur.ORANGE_MONEY.name())
                    .referenceUnique("CMD-1-abc")
                    .montant(BigDecimal.valueOf(5000))
                    .devise("XOF")
                    .statut(StatutPaiement.INITIEE.name())
                    .notifToken(notifToken)
                    .newEntity(false)
                    .build();
        }

        @Test
        @DisplayName("un notif_token inconnu ne fait RIEN (pas de save) et complète")
        void tokenInconnuNoop() {
            when(paymentRepository.findByNotifToken("NT-??")).thenReturn(Mono.empty());

            StepVerifier.create(service.traiterNotification(
                            new NotificationOrangeRequest("SUCCESS", "NT-??", "TX")))
                    .verifyComplete();

            verify(paymentRepository, never()).save(any());
        }

        @Test
        @DisplayName("le statut vient de l'API de statut, pas du corps : webhook 'SUCCESS' mais Status 'PENDING' -> PAS REUSSIE")
        void statutVientDeLApiPasDuCorps() {
            Payment p = enAttente("NT-1");
            when(paymentRepository.findByNotifToken("NT-1")).thenReturn(Mono.just(p));
            when(selecteur.pour(CodeFournisseur.ORANGE_MONEY)).thenReturn(orange);
            // Le corps dit SUCCESS ; la vérification (qui fait foi) dit EN_ATTENTE.
            when(orange.verifierStatut(any())).thenReturn(Mono.just(StatutPaiement.EN_ATTENTE));
            when(paymentRepository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));

            StepVerifier.create(service.traiterNotification(
                            new NotificationOrangeRequest("SUCCESS", "NT-1", "TX")))
                    .verifyComplete();

            assertThat(p.getStatut()).isEqualTo(StatutPaiement.EN_ATTENTE.name());
        }

        @Test
        @DisplayName("webhook valide + Status SUCCESS -> REUSSIE + txnid enregistré")
        void succesReconfirme() {
            Payment p = enAttente("NT-1");
            when(paymentRepository.findByNotifToken("NT-1")).thenReturn(Mono.just(p));
            when(selecteur.pour(CodeFournisseur.ORANGE_MONEY)).thenReturn(orange);
            when(orange.verifierStatut(any())).thenReturn(Mono.just(StatutPaiement.REUSSIE));
            when(paymentRepository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));

            StepVerifier.create(service.traiterNotification(
                            new NotificationOrangeRequest("SUCCESS", "NT-1", "TX-9")))
                    .verifyComplete();

            assertThat(p.getStatut()).isEqualTo(StatutPaiement.REUSSIE.name());
            assertThat(p.getTxnid()).isEqualTo("TX-9");
        }

        @Test
        @DisplayName("un paiement déjà terminal est idempotent : ni vérification ni save (anti-rejeu)")
        void terminalIdempotent() {
            Payment p = enAttente("NT-1");
            p.setStatut(StatutPaiement.REUSSIE.name());
            when(paymentRepository.findByNotifToken("NT-1")).thenReturn(Mono.just(p));

            StepVerifier.create(service.traiterNotification(
                            new NotificationOrangeRequest("FAILED", "NT-1", "TX")))
                    .verifyComplete();

            verify(orange, never()).verifierStatut(any());
            verify(paymentRepository, never()).save(any());
        }

        @Test
        @DisplayName("une notification sans notif_token est ignorée sans lecture en base")
        void sansTokenIgnore() {
            StepVerifier.create(service.traiterNotification(
                            new NotificationOrangeRequest("SUCCESS", "  ", "TX")))
                    .verifyComplete();

            verify(paymentRepository, never()).findByNotifToken(any());
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Consultation (propriétaire)")
    class Consultation {

        private Payment pour(String proprietaire, String statut) {
            return Payment.builder()
                    .id(UUID.randomUUID())
                    .commandeId("CMD-1")
                    .utilisateurId(proprietaire)
                    .provider(CodeFournisseur.ORANGE_MONEY.name())
                    .referenceUnique("CMD-1-abc")
                    .montant(BigDecimal.valueOf(5000))
                    .devise("XOF")
                    .statut(statut)
                    .newEntity(false)
                    .build();
        }

        @Test
        @DisplayName("le paiement d'autrui est introuvable (pas de fuite d'existence)")
        void paiementDAutruiIntrouvable() {
            Payment p = pour("proprio", StatutPaiement.INITIEE.name());
            when(paymentRepository.findById(p.getId())).thenReturn(Mono.just(p));

            StepVerifier.create(service.consulterStatut(p.getId(), "intrus"))
                    .expectErrorSatisfies(e -> assertThat(((PaiementException) e).getCode())
                            .isEqualTo(CodeErreurPaiement.PAIEMENT_INTROUVABLE))
                    .verify();
        }

        @Test
        @DisplayName("un paiement terminal est rendu tel quel, sans rappeler le fournisseur")
        void terminalPasDeRafraichissement() {
            Payment p = pour("user-1", StatutPaiement.REUSSIE.name());
            when(paymentRepository.findById(p.getId())).thenReturn(Mono.just(p));

            StepVerifier.create(service.consulterStatut(p.getId(), "user-1"))
                    .assertNext(r -> assertThat(r.statut()).isEqualTo(StatutPaiement.REUSSIE.name()))
                    .verifyComplete();

            verify(orange, never()).verifierStatut(any());
        }

        @Test
        @DisplayName("un paiement non terminal est rafraîchi depuis le fournisseur")
        void nonTerminalRafraichi() {
            Payment p = pour("user-1", StatutPaiement.INITIEE.name());
            when(paymentRepository.findById(p.getId())).thenReturn(Mono.just(p));
            when(selecteur.pour(CodeFournisseur.ORANGE_MONEY)).thenReturn(orange);
            when(orange.verifierStatut(any())).thenReturn(Mono.just(StatutPaiement.REUSSIE));
            when(paymentRepository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));

            StepVerifier.create(service.consulterStatut(p.getId(), "user-1"))
                    .assertNext(r -> assertThat(r.statut()).isEqualTo(StatutPaiement.REUSSIE.name()))
                    .verifyComplete();
        }

        @Test
        @DisplayName("si le fournisseur est injoignable, le dernier statut connu est rendu (pas de panne)")
        void fournisseurInjoignableRendDernierConnu() {
            Payment p = pour("user-1", StatutPaiement.EN_ATTENTE.name());
            when(paymentRepository.findById(p.getId())).thenReturn(Mono.just(p));
            when(selecteur.pour(CodeFournisseur.ORANGE_MONEY)).thenReturn(orange);
            when(orange.verifierStatut(any())).thenReturn(Mono.error(
                    new PaiementException(CodeErreurPaiement.FOURNISSEUR_INDISPONIBLE, "muet")));

            StepVerifier.create(service.consulterStatut(p.getId(), "user-1"))
                    .assertNext(r -> assertThat(r.statut()).isEqualTo(StatutPaiement.EN_ATTENTE.name()))
                    .verifyComplete();
        }
    }
}
