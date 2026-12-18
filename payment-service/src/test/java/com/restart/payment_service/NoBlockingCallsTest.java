package com.restart.payment_service;

import com.restart.commons.security.JwksKeyProvider;
import com.restart.payment_service.security.JwtAuthenticationWebFilter;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.blockhound.BlockHound;
import reactor.blockhound.BlockingOperationError;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Vérifie que la validation d'un jeton ne bloque aucun fil réactif.
 *
 * <h2>Pourquoi ce test existe</h2>
 *
 * La politique du dépôt est « zéro blocage sur le chemin d'une requête » — voir
 * {@code docs/NON-BLOCKING.md}. Un module sans ce test est un module où la
 * politique est écrite et jamais mesurée. payment-service est un service de
 * base ; il porte le même garde-fou que ses pairs réactifs.
 *
 * <h2>Ce que ce test garde reellement</h2>
 *
 * Tout appel bloquant introduit dans le filtre JWT — lecture de fichier, appel
 * JDBC, {@code Thread.sleep}, journalisation synchrone — sur le chemin du
 * succes comme sur celui du refus. Le controle negatif garantit que la
 * detection est bien armee, sans quoi les autres cas passeraient sans rien
 * mesurer.
 */
@DisplayName("payment-service : absence d'appels bloquants (BlockHound)")
class NoBlockingCallsTest {

    private static final String EMETTEUR = "interface-service";
    private static final String AUDIENCE = "payment-service";
    private static final Duration DELAI = Duration.ofSeconds(30);

    /** Engendree une fois : une paire RSA coute cher, et son contenu importe peu. */
    private static KeyPair paireDeCles;

    private JwtAuthenticationWebFilter filtre;
    private String jeton;

    @BeforeAll
    static void installerBlockHound() {
        paireDeCles = Jwts.SIG.RS256.keyPair().build();
        Schedulers.shutdownNow();
        BlockHound.install();
    }

    @BeforeEach
    void preparer() {
        JwksKeyProvider jwks = Mockito.mock(JwksKeyProvider.class);
        Mockito.when(jwks.getDefaultPublicKey())
                .thenReturn((RSAPublicKey) paireDeCles.getPublic());
        Mockito.when(jwks.keyLocator()).thenReturn(entete -> paireDeCles.getPublic());

        filtre = new JwtAuthenticationWebFilter(jwks);
        ReflectionTestUtils.setField(filtre, "expectedIssuer", EMETTEUR);
        ReflectionTestUtils.setField(filtre, "expectedAudience", AUDIENCE);
        ReflectionTestUtils.invokeMethod(filtre, "construireLAnalyseur");

        jeton = Jwts.builder()
                .subject("11111111-1111-1111-1111-111111111111")
                .issuer(EMETTEUR)
                .audience().add(AUDIENCE).and()
                .claim("roles", List.of("ADMIN"))
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(paireDeCles.getPrivate())
                .compact();
    }

    @Nested
    @DisplayName("Le detecteur est bien arme")
    class DetecteurArme {

        @Test
        @DisplayName("Un appel bloquant volontaire EST detecte")
        void appelBloquantDetecte() {
            assertThatThrownBy(() ->
                    Mono.fromCallable(() -> {
                                Thread.sleep(1);
                                return "jamais atteint";
                            })
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .hasCauseInstanceOf(BlockingOperationError.class);
        }
    }

    @Nested
    @DisplayName("La validation d'un jeton ne bloque pas")
    class ValidationNonBloquante {

        @Test
        @DisplayName("Un jeton valide traverse le filtre sans appel bloquant")
        void jetonValide() {
            MockServerWebExchange echange = MockServerWebExchange.from(
                    MockServerHttpRequest.method(HttpMethod.GET, "/payments/providers")
                            .header("Authorization", "Bearer " + jeton));

            assertThatCode(() ->
                    filtre.filter(echange, exchange -> Mono.empty())
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("Un jeton invalide est refuse sans appel bloquant")
        void jetonInvalide() {
            MockServerWebExchange echange = MockServerWebExchange.from(
                    MockServerHttpRequest.method(HttpMethod.GET, "/payments/providers")
                            .header("Authorization", "Bearer pas-un-jeton"));

            assertThatCode(() ->
                    filtre.filter(echange, exchange -> Mono.empty())
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("Dix validations d'affilee ne bloquent jamais")
        void validationsRepetees() {
            assertThatCode(() -> {
                for (int tour = 0; tour < 10; tour++) {
                    MockServerWebExchange echange = MockServerWebExchange.from(
                            MockServerHttpRequest.method(HttpMethod.GET, "/admin/payments/providers")
                                    .header("Authorization", "Bearer " + jeton));

                    filtre.filter(echange, exchange -> Mono.empty())
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI);
                }
            }).doesNotThrowAnyException();
        }
    }
}
