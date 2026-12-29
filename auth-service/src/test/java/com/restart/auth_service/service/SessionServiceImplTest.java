package com.restart.auth_service.service;

import com.restart.auth_service.client.InterfaceServiceClient;
import com.restart.auth_service.entities.RefreshToken;
import com.restart.auth_service.event.SessionEventPublisher;
import com.restart.auth_service.repository.RefreshTokenRepository;
import com.restart.auth_service.service.impl.SessionServiceImpl;
import com.restart.commons.session.SessionRevokedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Fermer une session côté serveur doit cesser le push de l'appareil concerné.
 *
 * <h2>Le trou que ferment ces tests</h2>
 *
 * La déconnexion volontaire prévenait notification-service, mais les révocations
 * SUBIES — bannissement (qui passe par {@link SessionServiceImpl#fermerToutes}),
 * « ce n'était pas moi » ({@link SessionServiceImpl#fermerAppareil}), expulsion à
 * distance d'une session ({@link SessionServiceImpl#fermer}) — ne publiaient rien.
 * Le jeton push de l'appareil quitté survivait, et le compte continuait d'y
 * recevoir alertes et montants, sur un appareil dont il est pourtant sorti.
 *
 * <p>On publie donc un {@link SessionRevokedEvent} par appareil DISTINCT
 * effectivement révoqué — pas un par session, et rien pour une session sans
 * identifiant d'appareil, qu'on ne saurait cibler sans risquer d'en couper une
 * autre au hasard.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SessionServiceImpl : la fermeture cesse le push de l'appareil")
class SessionServiceImplTest {

    private static final String USER = "user-1";

    @Mock
    private RefreshTokenRepository refreshTokenRepository;
    @Mock
    private InterfaceServiceClient interfaceServiceClient;
    @Mock
    private SessionEventPublisher sessionEventPublisher;

    private SessionServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new SessionServiceImpl(refreshTokenRepository, interfaceServiceClient,
                sessionEventPublisher);
        when(refreshTokenRepository.save(any(RefreshToken.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
        when(sessionEventPublisher.publishRevoked(any())).thenReturn(Mono.empty());
    }

    /** Une session sans {@code accessJti} : l'expulsion immédiate est un no-op. */
    private RefreshToken session(String id, String deviceId) {
        RefreshToken jeton = RefreshToken.builder()
                .userId(USER)
                .empreinte("emp-" + id)
                .isRevoked(false)
                .expiresAt(LocalDateTime.now().plusDays(1))
                .deviceId(deviceId)
                .build();
        jeton.setId(id);
        return jeton;
    }

    @Test
    @DisplayName("fermerAppareil publie une révocation distante pour CET appareil")
    void fermerAppareilPublie() {
        when(refreshTokenRepository.findByUserIdAndIsRevokedFalse(USER))
                .thenReturn(Flux.just(session("s1", "dev-A"), session("s2", "dev-B")));

        StepVerifier.create(service.fermerAppareil(USER, "dev-A"))
                .expectNext(1L)
                .verifyComplete();

        ArgumentCaptor<SessionRevokedEvent> capteur =
                ArgumentCaptor.forClass(SessionRevokedEvent.class);
        verify(sessionEventPublisher).publishRevoked(capteur.capture());
        assertThat(capteur.getValue().deviceId()).isEqualTo("dev-A");
        assertThat(capteur.getValue().userId()).isEqualTo(USER);
        assertThat(capteur.getValue().reason())
                .isEqualTo(SessionRevokedEvent.Reason.REVOCATION_DISTANTE);
    }

    @Test
    @DisplayName("fermer publie pour l'appareil de la session fermée")
    void fermerPublie() {
        when(refreshTokenRepository.findById("s1"))
                .thenReturn(Mono.just(session("s1", "dev-A")));

        StepVerifier.create(service.fermer(USER, "s1")).verifyComplete();

        ArgumentCaptor<SessionRevokedEvent> capteur =
                ArgumentCaptor.forClass(SessionRevokedEvent.class);
        verify(sessionEventPublisher).publishRevoked(capteur.capture());
        assertThat(capteur.getValue().deviceId()).isEqualTo("dev-A");
    }

    @Test
    @DisplayName("fermerToutes publie UN avis par appareil DISTINCT, rien pour la session sans appareil")
    void fermerToutesPublieParAppareilDistinct() {
        when(refreshTokenRepository.findByUserIdAndIsRevokedFalse(USER))
                .thenReturn(Flux.just(session("s1", "dev-A"), session("s2", "dev-A"),
                        session("s3", "dev-B"), session("s4", null)));

        StepVerifier.create(service.fermerToutes(USER, false, null))
                .expectNext(4L)
                .verifyComplete();

        ArgumentCaptor<SessionRevokedEvent> capteur =
                ArgumentCaptor.forClass(SessionRevokedEvent.class);
        verify(sessionEventPublisher, times(2)).publishRevoked(capteur.capture());
        assertThat(capteur.getAllValues())
                .extracting(SessionRevokedEvent::deviceId)
                .containsExactlyInAnyOrder("dev-A", "dev-B");
    }

    @Test
    @DisplayName("fermerAppareil sans identifiant : ne publie pas")
    void fermerAppareilSansIdentifiantNePubliePas() {
        StepVerifier.create(service.fermerAppareil(USER, "  "))
                .expectNext(0L)
                .verifyComplete();

        verify(sessionEventPublisher, never()).publishRevoked(any());
    }
}
