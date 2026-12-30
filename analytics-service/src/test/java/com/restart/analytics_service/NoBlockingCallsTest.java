package com.restart.analytics_service;

import com.restart.analytics_service.filter.GatewayAccessWebFilter;
import com.restart.commons.security.HMACSignatureUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.blockhound.BlockHound;
import reactor.blockhound.BlockingOperationError;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifie que le chemin d'une requete ne bloque aucun fil reactif dans
 * analytics-service.
 *
 * <h2>Ce qui est exerce, et pourquoi</h2>
 *
 * {@link GatewayAccessWebFilter} s'execute sur CHAQUE requete, avant tout le
 * reste, et calcule un HMAC : c'est le seul code de ce module qui tourne
 * systematiquement sur le fil d'entree, donc le plus a risque.
 *
 * <h2>Ce qui n'est PAS exerce, et c'est delibere</h2>
 *
 * R2DBC, Redis reactif et les WebClient sortants passent par Netty : leur
 * caractere non bloquant est celui du pilote, pas de ce module. L'agregation
 * ({@code CalculPopulariteJob}) bloque VOLONTAIREMENT sur le fil du planificateur
 * (pas une EventLoop) pour la semantique {@code fixedDelay} — hors perimetre de
 * BlockHound.
 *
 * <h2>Le controle negatif n'est pas une formalite</h2>
 *
 * C'est le seul test dont l'echec signifie « la detection est morte » plutot que
 * « le code a regresse ».
 */
@DisplayName("analytics-service : absence d'appels bloquants (BlockHound)")
class NoBlockingCallsTest {

    private static final String SECRET = "secret-de-passerelle-pour-test";
    private static final Duration DELAI = Duration.ofSeconds(30);

    private GatewayAccessWebFilter filtre;

    /**
     * Remet les ordonnanceurs a neuf, PUIS installe BlockHound. Reactor met
     * l'ordonnanceur {@code parallel} en cache des sa premiere utilisation ; s'il
     * tombe apres l'installation, le cache retient des fils sans le marqueur
     * {@code NonBlocking} sur lequel repose la detection.
     */
    @BeforeAll
    static void installerBlockHound() {
        Schedulers.shutdownNow();
        BlockHound.install();
    }

    @BeforeEach
    void preparer() {
        filtre = new GatewayAccessWebFilter(new HMACSignatureUtil());
        // Hors conteneur, les @Value ne sont pas injectes : sans le secret le
        // filtre refuserait avant tout calcul. Le port de management reste a -1.
        ReflectionTestUtils.setField(filtre, "gatewaySecretKey", SECRET);
        ReflectionTestUtils.setField(filtre, "portDeManagement", -1);
    }

    private ServerWebExchange requeteSignee(String chemin) {
        String horodatage = String.valueOf(System.currentTimeMillis());
        String idRequete = UUID.randomUUID().toString();
        var hmac = new HMACSignatureUtil();
        String donnees = hmac.buildSignatureData(
                horodatage, chemin, HttpMethod.GET.name(), idRequete);

        var requete = MockServerHttpRequest.get(chemin)
                .header("X-Gateway-Timestamp", horodatage)
                .header("X-Gateway-Request-Id", idRequete)
                .header("X-Gateway-Signature", hmac.generateSignature(SECRET, donnees))
                .build();

        return surLoopback(requete);
    }

    private ServerWebExchange surLoopback(MockServerHttpRequest requete) {
        return MockServerWebExchange.from(requete).mutate()
                .request(new ServerHttpRequestDecorator(requete) {
                    @Override
                    public InetSocketAddress getRemoteAddress() {
                        return new InetSocketAddress("127.0.0.1", 54321);
                    }
                }).build();
    }

    // ==================================================================
    @Nested
    @DisplayName("Le controle negatif : la detection est bien armee")
    class DetectionArmee {

        @Test
        @DisplayName("un Thread.sleep sur un fil reactif est bien detecte")
        void sleepDetecte() {
            assertThatThrownBy(() ->
                    Mono.fromCallable(() -> {
                                Thread.sleep(1);
                                return "jamais atteint";
                            })
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .withFailMessage("""
                            BlockHound n'a RIEN detecte sur un Thread.sleep.

                            La detection n'est pas armee, et tous les autres cas de ce \
                            fichier passent donc sans rien mesurer. Verifier l'ordre \
                            dans @BeforeAll : Schedulers.shutdownNow() DOIT preceder \
                            BlockHound.install().""")
                    .hasRootCauseInstanceOf(BlockingOperationError.class);
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le filtre d'acces, sur chaque requete")
    class FiltreDAcces {

        @Test
        @DisplayName("une requete signee traverse sans blocage")
        void signeeNonBloquante() {
            ServerWebExchange echange = requeteSignee("/reco/populaires");
            assertThatCode(() ->
                    Mono.defer(() -> filtre.filter(echange, e -> Mono.empty()))
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("un refus pour signature absente ne bloque pas non plus")
        void refus() {
            ServerWebExchange echange = surLoopback(
                    MockServerHttpRequest.get("/analytics/events").build());
            assertThatCode(() ->
                    Mono.defer(() -> filtre.filter(echange, e -> Mono.empty()))
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("une sonde traverse sans blocage")
        void sonde() {
            var echange = MockServerWebExchange.from(
                    MockServerHttpRequest.get("/actuator/health").build());
            assertThatCode(() ->
                    Mono.defer(() -> filtre.filter(echange, e -> Mono.empty()))
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .doesNotThrowAnyException();
        }
    }
}
