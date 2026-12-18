package com.restart.interface_service.controller;

import com.restart.commons.totp.TotpService;
import com.restart.interface_service.entity.User;
import com.restart.interface_service.repository.UserRepository;
import com.restart.interface_service.service.EmailService;
import com.restart.interface_service.service.GeoLocationService;
import com.restart.interface_service.service.IDevJwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Enrôlement du second facteur administrateur, en DEUX temps.
 *
 * <h2>Le défaut corrigé : « confiance au premier usage »</h2>
 *
 * L'enrôlement activait {@code totpEnabled=true} et renvoyait le secret au vu du
 * mot de passe SEUL, sans jamais prouver qu'un code valide était produisible. Un
 * second facteur était donc déclaré actif sur la seule foi du mot de passe — un
 * enrôlement raté (secret mal recopié, horloge décalée) laissait l'administrateur
 * devant un compte exigeant un code qu'il ne peut pas fournir.
 *
 * <p>Désormais : {@code /admin/totp/enroll} REMET le secret sans activer, et
 * {@code /admin/totp/confirm} VÉRIFIE un code avant d'activer. Ces tests exercent
 * les deux étapes directement sur le contrôleur.
 */
@DisplayName("AdminController - enrôlement du second facteur en deux temps")
class AdminEnrolementTest {

    private static final String EMAIL = "admin@exemple.test";
    private static final String MDP = "MotDePasseAdmin1!";
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private static final String CODE = "123456";

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private TotpService totpService;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        userRepository = Mockito.mock(UserRepository.class);
        passwordEncoder = Mockito.mock(PasswordEncoder.class);
        totpService = Mockito.mock(TotpService.class);
        when(userRepository.save(any())).thenAnswer(i -> Mono.just(i.getArgument(0)));
        when(passwordEncoder.matches(eq(MDP), anyString())).thenReturn(true);
        when(totpService.generateQrCodeUrl(anyString(), anyString(), anyString()))
                .thenReturn("otpauth://totp/exemple");

        AdminController controleur = new AdminController(
                userRepository, passwordEncoder, totpService,
                Mockito.mock(IDevJwtService.class),
                Mockito.mock(EmailService.class),
                Mockito.mock(GeoLocationService.class),
                Mockito.mock(ReactiveStringRedisTemplate.class));

        // controllerAdvice OBLIGATOIRE : sans lui, bindToController laisse une
        // BusinessException remonter en 500 au lieu du statut nommé du code
        // d'erreur. C'est le piège « montage sans advice » déjà documenté ici.
        client = WebTestClient.bindToController(controleur)
                .controllerAdvice(new com.restart.interface_service.exception.GlobalExceptionHandler())
                .build();
    }

    /** Un admin au secret posé par le semis, second facteur PAS encore actif. */
    private User adminNonActif() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail(EMAIL);
        user.setPasswordHash("$2a$12$peu-importe");
        user.setTotpSecret(SECRET);
        user.setTotpEnabled(false);
        return user;
    }

    private WebTestClient.ResponseSpec enroler(Map<String, String> corps) {
        return client.post().uri("/admin/totp/enroll")
                .contentType(MediaType.APPLICATION_JSON).bodyValue(corps).exchange();
    }

    private WebTestClient.ResponseSpec confirmer(Map<String, String> corps) {
        return client.post().uri("/admin/totp/confirm")
                .contentType(MediaType.APPLICATION_JSON).bodyValue(corps).exchange();
    }

    // ==================================================================
    @Nested
    @DisplayName("Étape 1 : démarrer ne DOIT PAS activer")
    class Demarrer {

        @Test
        @DisplayName("rend le secret mais n'active PAS le second facteur")
        void rendLeSecretSansActiver() {
            User user = adminNonActif();
            when(userRepository.findByEmail(EMAIL)).thenReturn(Mono.just(user));

            enroler(Map.of("email", EMAIL, "password", MDP))
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.secret").isEqualTo(SECRET);

            // LE POINT. Aucune activation ici : l'ancien code posait
            // totpEnabled=true sur le seul mot de passe (confiance au premier
            // usage). On ne doit RIEN enregistrer tant qu'un code n'est pas prouvé.
            assertThat(user.getTotpEnabled()).isFalse();
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("refuse si le second facteur est déjà actif")
        void refuseSiDejaActif() {
            User user = adminNonActif();
            user.setTotpEnabled(true);
            when(userRepository.findByEmail(EMAIL)).thenReturn(Mono.just(user));

            enroler(Map.of("email", EMAIL, "password", MDP))
                    .expectStatus().isEqualTo(
                            com.restart.interface_service.constants.CodeErreurInterface
                                    .ADMIN_2FA_DEJA_ACTIF.statut());
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Étape 2 : confirmer active, mais SEULEMENT sur preuve d'un code")
    class Confirmer {

        @Test
        @DisplayName("un code VALIDE active le second facteur")
        void codeValideActive() {
            User user = adminNonActif();
            when(userRepository.findByEmail(EMAIL)).thenReturn(Mono.just(user));
            when(totpService.validateTotpCode(SECRET, CODE)).thenReturn(Mono.just(true));

            confirmer(Map.of("email", EMAIL, "password", MDP, "code", CODE))
                    .expectStatus().isOk();

            assertThat(user.getTotpEnabled()).isTrue();
            verify(userRepository).save(any());
        }

        @Test
        @DisplayName("un code FAUX n'active RIEN")
        void codeFauxNActivePas() {
            User user = adminNonActif();
            when(userRepository.findByEmail(EMAIL)).thenReturn(Mono.just(user));
            when(totpService.validateTotpCode(SECRET, CODE)).thenReturn(Mono.just(false));

            confirmer(Map.of("email", EMAIL, "password", MDP, "code", CODE))
                    .expectStatus().isEqualTo(
                            com.restart.interface_service.constants.CodeErreurInterface
                                    .ADMIN_AUTH_REFUSEE.statut());

            // La preuve a échoué : le facteur reste INACTIF, rien n'est enregistré.
            assertThat(user.getTotpEnabled()).isFalse();
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("sans le champ code, la confirmation est refusée")
        void codeManquant() {
            confirmer(Map.of("email", EMAIL, "password", MDP))
                    .expectStatus().isEqualTo(
                            com.restart.interface_service.constants.CodeErreurInterface
                                    .ADMIN_CHAMPS_REQUIS.statut());
        }
    }
}
