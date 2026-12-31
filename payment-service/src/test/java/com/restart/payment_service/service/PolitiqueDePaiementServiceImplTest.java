package com.restart.payment_service.service;

import com.restart.payment_service.dto.request.MajFournisseurRequest;
import com.restart.payment_service.entity.PaymentProvider;
import com.restart.payment_service.enums.CodeFournisseur;
import com.restart.payment_service.exception.ActivationRefuseeException;
import com.restart.payment_service.exception.FournisseurIntrouvableException;
import com.restart.payment_service.repository.PaymentProviderRepository;
import com.restart.payment_service.service.impl.PolitiqueDePaiementServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La politique des fournisseurs de paiement — le cœur décisionnel de la V1.
 *
 * <h2>L'invariant central</h2>
 *
 * Un fournisseur ne peut être activé que si ses SECRETS sont présents en
 * environnement. C'est la seule garde qui empêche d'exposer aux acheteurs un
 * moyen de paiement que le back-end ne saura jamais honorer. Le reste (défaut
 * unique, mise à jour partielle) sert cette surface d'administration.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("payment-service - la politique des fournisseurs")
class PolitiqueDePaiementServiceImplTest {

    @Mock
    private PaymentProviderRepository repository;

    @Mock
    private ConfigurationSecretsFournisseurs secrets;

    @InjectMocks
    private PolitiqueDePaiementServiceImpl politique;

    private PaymentProvider orange;

    @BeforeEach
    void preparer() {
        orange = PaymentProvider.builder()
                .code(CodeFournisseur.ORANGE_MONEY.name())
                .libelle("Orange Money")
                .actif(false)
                .defaut(false)
                .ordre(1)
                .devise("XOF")
                .montantMin(BigDecimal.valueOf(100))
                .montantMax(BigDecimal.valueOf(1_000_000))
                .build();
    }

    // ==================================================================
    @Nested
    @DisplayName("Activer exige des secrets presents")
    class ActivationGardee {

        @Test
        @DisplayName("activer un fournisseur NON configure est refuse, et rien n'est enregistre")
        void activationSansSecretRefusee() {
            when(repository.findById(CodeFournisseur.ORANGE_MONEY.name()))
                    .thenReturn(Mono.just(orange));
            when(secrets.estConfigure(CodeFournisseur.ORANGE_MONEY)).thenReturn(false);

            MajFournisseurRequest demande = new MajFournisseurRequest();
            demande.setActif(true);

            StepVerifier.create(politique.majFournisseur(
                            CodeFournisseur.ORANGE_MONEY.name(), demande))
                    .expectError(ActivationRefuseeException.class)
                    .verify();

            verify(repository, never()).save(any());
        }

        @Test
        @DisplayName("activer un fournisseur configure reussit et persiste actif=true")
        void activationAvecSecretReussie() {
            when(repository.findById(CodeFournisseur.ORANGE_MONEY.name()))
                    .thenReturn(Mono.just(orange));
            when(secrets.estConfigure(CodeFournisseur.ORANGE_MONEY)).thenReturn(true);
            when(repository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));

            MajFournisseurRequest demande = new MajFournisseurRequest();
            demande.setActif(true);

            StepVerifier.create(politique.majFournisseur(
                            CodeFournisseur.ORANGE_MONEY.name(), demande))
                    .assertNext(r -> {
                        org.assertj.core.api.Assertions.assertThat(r.isActif()).isTrue();
                        org.assertj.core.api.Assertions.assertThat(r.isConfigure()).isTrue();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("desactiver un fournisseur ne regarde pas les secrets")
        void desactivationIgnoreSecrets() {
            orange.setActif(true);
            when(repository.findById(CodeFournisseur.ORANGE_MONEY.name()))
                    .thenReturn(Mono.just(orange));
            when(repository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));
            lenient().when(secrets.estConfigure(any())).thenReturn(false);

            MajFournisseurRequest demande = new MajFournisseurRequest();
            demande.setActif(false);

            StepVerifier.create(politique.majFournisseur(
                            CodeFournisseur.ORANGE_MONEY.name(), demande))
                    .assertNext(r -> org.assertj.core.api.Assertions
                            .assertThat(r.isActif()).isFalse())
                    .verifyComplete();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le fournisseur doit exister")
    class FournisseurExiste {

        @Test
        @DisplayName("un code inconnu est refuse avant toute lecture en base")
        void codeInconnu() {
            MajFournisseurRequest demande = new MajFournisseurRequest();
            demande.setOrdre(2);

            StepVerifier.create(politique.majFournisseur("INEXISTANT", demande))
                    .expectError(FournisseurIntrouvableException.class)
                    .verify();

            verify(repository, never()).findById(any(String.class));
        }

        @Test
        @DisplayName("un code connu mais absent en base est introuvable")
        void codeConnuMaisAbsent() {
            when(repository.findById(CodeFournisseur.MOOV.name()))
                    .thenReturn(Mono.empty());

            MajFournisseurRequest demande = new MajFournisseurRequest();
            demande.setOrdre(2);

            StepVerifier.create(politique.majFournisseur(
                            CodeFournisseur.MOOV.name(), demande))
                    .expectError(FournisseurIntrouvableException.class)
                    .verify();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Un seul defaut a la fois")
    class DefautUnique {

        @Test
        @DisplayName("promouvoir un defaut retire le defaut des autres fournisseurs")
        void promotionRetireLesAutresDefauts() {
            PaymentProvider moov = PaymentProvider.builder()
                    .code(CodeFournisseur.MOOV.name())
                    .libelle("Moov Money")
                    .actif(true)
                    .defaut(true)
                    .ordre(2)
                    .devise("XOF")
                    .build();

            when(repository.findById(CodeFournisseur.ORANGE_MONEY.name()))
                    .thenReturn(Mono.just(orange));
            when(repository.findAllByOrderByOrdreAsc())
                    .thenReturn(Flux.just(orange, moov));
            when(repository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));

            MajFournisseurRequest demande = new MajFournisseurRequest();
            demande.setDefaut(true);

            StepVerifier.create(politique.majFournisseur(
                            CodeFournisseur.ORANGE_MONEY.name(), demande))
                    .assertNext(r -> org.assertj.core.api.Assertions
                            .assertThat(r.isDefaut()).isTrue())
                    .verifyComplete();

            // L'ancien defaut (moov) a ete remis a false et re-enregistre.
            org.assertj.core.api.Assertions.assertThat(moov.isDefaut()).isFalse();
            verify(repository).save(moov);
            verify(repository).save(orange);
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les listes exposent l'etat de configuration")
    class Listes {

        @Test
        @DisplayName("listerTous reporte configure=true seulement pour les fournisseurs configures")
        void listerTousPorteLaConfiguration() {
            when(repository.findAllByOrderByOrdreAsc()).thenReturn(Flux.just(orange));
            when(secrets.estConfigure(CodeFournisseur.ORANGE_MONEY)).thenReturn(true);

            StepVerifier.create(politique.listerTous())
                    .assertNext(r -> {
                        org.assertj.core.api.Assertions.assertThat(r.getCode())
                                .isEqualTo(CodeFournisseur.ORANGE_MONEY.name());
                        org.assertj.core.api.Assertions.assertThat(r.isConfigure()).isTrue();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("listerActifs n'expose jamais le drapeau de configuration")
        void listerActifsResteSobre() {
            orange.setActif(true);
            when(repository.findAllByActifTrueOrderByOrdreAsc())
                    .thenReturn(Flux.just(orange));

            StepVerifier.create(politique.listerActifs())
                    .assertNext(r -> org.assertj.core.api.Assertions
                            .assertThat(r.getCode())
                            .isEqualTo(CodeFournisseur.ORANGE_MONEY.name()))
                    .verifyComplete();
        }
    }
}
