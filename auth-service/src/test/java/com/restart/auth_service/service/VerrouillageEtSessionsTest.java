package com.restart.auth_service.service;

import com.restart.auth_service.entities.RefreshToken;
import com.restart.auth_service.entities.User;
import com.restart.auth_service.metrics.AuthMetrics;
import com.restart.auth_service.repository.UserRepository;
import com.restart.auth_service.service.impl.AccountLockoutServiceImpl;
import com.restart.auth_service.service.impl.AuthServiceImpl;
import com.restart.auth_service.service.impl.ConfirmationDeContactServiceImpl;
import com.restart.auth_service.service.securite.PolitiqueDeVerrouillage;
import com.restart.auth_service.service.securite.PolitiqueDeVerrouillage.SeuilVerrouillage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verrouiller un compte doit fermer ses sessions.
 *
 * <h2>Ce que le verrouillage ne faisait pas</h2>
 *
 * Il empechait de se connecter, et <b>seulement</b> cela. Les sessions deja
 * ouvertes vivaient leur vie : le jeton de rafraichissement restait valable et
 * renouvelait l'acces. L'administrateur voyait « compte verrouille » pendant que
 * la personne gardait son acces — le verrou portait sur la porte d'entree, pas
 * sur qui etait deja entre.
 *
 * <p>Et sur le chemin du rafraichissement, le verrou n'etait meme pas consulte :
 * {@code assurerNonVerrouille} etait appele par la connexion normale et par la
 * connexion administrateur, deux chemins sur trois. C'est le motif de toute
 * cette base — une protection ecrite, presente, et non atteinte sur un chemin.
 *
 * <h2>Ce que ces tests ne pretendent pas</h2>
 *
 * Le jeton d'acces deja emis reste valable jusqu'a son echeance : c'est la
 * nature d'un JWT, et le raccourcir demanderait une consultation en base a
 * chaque requete, ce que la politique de cette plateforme refuse. Ce qui est
 * coupe, c'est le <b>renouvellement</b>.
 */
@DisplayName("Verrouillage : les sessions ouvertes sont fermees")
class VerrouillageEtSessionsTest {

    private static final String IDENTIFIANT = "+22374427759";

    private UserRepository userRepository;
    private List<User> sessionsFermeesPour;
    private AccountLockoutServiceImpl verrouillage;
    private User compte;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        sessionsFermeesPour = new ArrayList<>();

        compte = new User();
        compte.setId("utilisateur-1");
        compte.setPhoneNumber(IDENTIFIANT);
        compte.setFailedLoginAttempts(0);
        compte.setIsLocked(false);

        when(userRepository.findByPhoneNumber(anyString())).thenReturn(Mono.just(compte));
        when(userRepository.save(any(User.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));

        // Politique de verrouillage fixe : seuil 3, durée 30 min. Le service ne
        // sait pas d'où la valeur vient (politique publiée ou config) — le test
        // n'a donc pas besoin de Redis.
        PolitiqueDeVerrouillage politique = () -> Mono.just(new SeuilVerrouillage(3, 30));
        verrouillage = new AccountLockoutServiceImpl(userRepository, metriques(),
                revocationQuiEnregistre(), politique);
    }

    private AuthMetrics metriques() {
        return new AuthMetrics(new SimpleMeterRegistry());
    }

    /** Revocation qui note sur quel compte elle a ete appelee. */
    private IRefreshTokenService revocationQuiEnregistre() {
        return new IRefreshTokenService() {
            @Override
            public Mono<RefreshToken> createRefreshToken(User user, String ip, String ua,
                                                         String accessJti) {
                return Mono.empty();
            }

            @Override
            public Mono<RefreshToken> validateAndGetRefreshToken(String token) {
                return Mono.empty();
            }

            @Override
            public Mono<Void> revokeToken(String token) {
                return Mono.empty();
            }

            @Override
            public Mono<Long> revoquerToutesLesSessions() {
                return Mono.just(0L);
            }

            @Override
            public Mono<Void> revokeAllUserTokens(User user) {
                sessionsFermeesPour.add(user);
                return Mono.empty();
            }

            @Override
            public Mono<Void> cleanupExpiredTokens() {
                return Mono.empty();
            }
        };
    }

    // ==================================================================
    @Nested
    @DisplayName("Verrouillage administratif")
    class VerrouillageAdministratif {

        @Test
        @DisplayName("verrouiller ferme les sessions ouvertes")
        void verrouillerFermeLesSessions() {
            verrouillage.lockAccount(IDENTIFIANT, 30).block();

            assertThat(sessionsFermeesPour)
                    .withFailMessage("""
                            Le verrouillage n'a ferme aucune session.

                            Le compte ne peut plus se connecter, mais qui detient \
                            deja un refresh token continue de renouveler son \
                            acces. L'administrateur voit « compte verrouille » et \
                            la personne garde l'acces.""")
                    .hasSize(1);
            assertThat(sessionsFermeesPour.get(0).getId()).isEqualTo("utilisateur-1");
        }

        @Test
        @DisplayName("le verrou est bien pose en base, en plus de la fermeture")
        void verrouPoseEnBase() {
            // La fermeture des sessions ne remplace pas le verrou : sans lui,
            // la personne se reconnecte immediatement et obtient une session
            // neuve.
            verrouillage.lockAccount(IDENTIFIANT, 30).block();

            assertThat(compte.getIsLocked()).isTrue();
            assertThat(compte.getLockedUntil()).isNotNull();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Verrouillage automatique au seuil")
    class VerrouillageAutomatique {

        /**
         * Le cas qu'un attaquant peut provoquer lui-meme.
         *
         * <p>Qui a reussi une connexion puis epuise le compteur d'echecs
         * garderait son acces si le verrouillage automatique ne fermait pas les
         * sessions : le verrou ne generait alors que le proprietaire legitime.
         */
        @Test
        @DisplayName("atteindre le seuil ferme aussi les sessions")
        void seuilAtteintFermeLesSessions() {
            compte.setFailedLoginAttempts(2);

            Boolean verrouille = verrouillage.enregistrerEchec(compte).block();

            assertThat(verrouille).isTrue();
            assertThat(sessionsFermeesPour)
                    .withFailMessage("""
                            Le verrouillage automatique n'a ferme aucune session.

                            Un attaquant qui a deja une session la conserve en \
                            declenchant lui-meme le verrou.""")
                    .hasSize(1);
        }

        @Test
        @DisplayName("un echec SOUS le seuil ne ferme rien")
        void echecSousLeSeuilNeFermeRien() {
            // Fermer les sessions a chaque echec deconnecterait une personne
            // qui se trompe une fois de mot de passe sur un autre appareil.
            compte.setFailedLoginAttempts(0);

            Boolean verrouille = verrouillage.enregistrerEchec(compte).block();

            assertThat(verrouille).isFalse();
            assertThat(sessionsFermeesPour)
                    .withFailMessage("un simple echec a ferme les sessions : une "
                            + "faute de frappe deconnecterait tous les appareils")
                    .isEmpty();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Non-regression : l'increment d'echec survit au rollback de l'appelant")
    class IsolationTransactionnelle {

        /**
         * La faille qu'un pentest a trouvee, et le garde-fou qui l'empeche de
         * revenir.
         *
         * <p>Sur mauvais mot de passe, {@code enregistrerEchec} ecrit l'increment
         * de {@code failed_login_attempts} PUIS le chemin appelant se termine par
         * une erreur ({@code INVALID_CREDENTIALS}). Quand ce chemin etait
         * {@code @Transactional}, le rollback declenche par l'erreur <b>annulait
         * l'increment</b> : le seuil n'etait jamais atteint, aucun compte ne se
         * verrouillait, la force brute en ligne du mot de passe etait illimitee
         * (mesure en boite noire : compteur pose a seuil-1, un echec, compteur
         * inchange).
         *
         * <p>Le correctif suit le patron deja eprouve pour le compteur d'essais OTP
         * ({@code VerificationCodeServiceImpl}) : la phase de VERIFICATION
         * d'identifiants ne porte AUCUNE transaction, donc l'increment auto-commite
         * et survit a l'erreur de refus. On NE met PAS {@code enregistrerEchec} en
         * {@code REQUIRES_NEW} : ce serait une transaction imbriquee qui se
         * bloquerait sur le verrou de ligne tenu par la liberation de verrou expire
         * faite en amont dans la meme requete (interblocage + risque d'epuisement
         * du pool).
         *
         * <p>Verifier le rollback reel demanderait une base transactionnelle vivante
         * (Testcontainers), hors du perimetre de ces tests unitaires. On garde donc
         * la PROPRIETE qui corrige la faille : ni {@code enregistrerEchec} ni les
         * chemins qui comptent un echec d'identifiant ne doivent etre
         * {@code @Transactional}. Reposer l'annotation sur l'un d'eux reintroduirait
         * exactement le trou, et ferait echouer ce test.
         */
        @Test
        @DisplayName("enregistrerEchec ne porte aucune transaction (sinon le rollback de l'appelant l'annule)")
        void enregistrerEchecNestPasTransactionnel() throws NoSuchMethodException {
            Method methode = AccountLockoutServiceImpl.class
                    .getMethod("enregistrerEchec", User.class);

            assertThat(methode.getAnnotation(Transactional.class))
                    .withFailMessage("""
                            enregistrerEchec est redevenu @Transactional.

                            Cette methode ecrit l'increment du compteur d'echecs ; \
                            elle doit auto-commiter. La rendre transactionnelle (ou \
                            REQUIRES_NEW) la ferait soit annuler par le rollback de \
                            l'appelant, soit interbloquer sur le verrou de ligne \
                            libere en amont. La force brute du mot de passe \
                            redeviendrait illimitee.""")
                    .isNull();
        }

        @Test
        @DisplayName("les chemins de verification d'identifiants ne sont pas @Transactional")
        void lesCheminsDeVerificationNeSontPasTransactionnels() {
            assertAucuneTransactionSur(AuthServiceImpl.class, "login");
            assertAucuneTransactionSur(AuthServiceImpl.class, "changerMotDePasse");
            // Connexion par OTP : passent aussi par verifyPassword -> enregistrerEchec.
            assertAucuneTransactionSur(AuthServiceImpl.class, "verifyPhoneAuth");
            assertAucuneTransactionSur(AuthServiceImpl.class, "verifyEmailAuth");
            assertAucuneTransactionSur(
                    ConfirmationDeContactServiceImpl.class, "demanderChangementDeTelephone");
            assertAucuneTransactionSur(
                    ConfirmationDeContactServiceImpl.class, "demanderChangementDEmail");
        }

        /**
         * Aucune methode publique de ce nom ne doit porter {@code @Transactional} :
         * toutes comptent un echec d'identifiant via {@code enregistrerEchec} puis
         * levent une erreur, et une transaction annulerait cet increment.
         */
        private void assertAucuneTransactionSur(Class<?> type, String nomMethode) {
            List<Method> correspondantes = new ArrayList<>();
            for (Method m : type.getDeclaredMethods()) {
                if (m.getName().equals(nomMethode)) {
                    correspondantes.add(m);
                }
            }
            assertThat(correspondantes)
                    .withFailMessage("methode introuvable : %s.%s (signature renommee ?)",
                            type.getSimpleName(), nomMethode)
                    .isNotEmpty();
            for (Method m : correspondantes) {
                assertThat(m.getAnnotation(Transactional.class))
                        .withFailMessage("""
                                %s.%s est redevenu @Transactional.

                                Ce chemin compte un echec de mot de passe puis leve \
                                une erreur : la transaction annule l'increment et \
                                rouvre un oracle de mot de passe sans frein.""",
                                type.getSimpleName(), nomMethode)
                        .isNull();
            }
        }
    }
}
