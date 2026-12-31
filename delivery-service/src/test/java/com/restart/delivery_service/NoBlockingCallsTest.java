package com.restart.delivery_service;

import com.restart.commons.security.HMACSignatureUtil;
import com.restart.delivery_service.filter.GatewayAccessWebFilter;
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
 * Vérifie que le chemin d'une requête ne bloque aucun fil réactif dans
 * delivery-service (critère P2 « BlockHound vert »).
 *
 * <h2>Ce qui est exercé, et pourquoi</h2>
 *
 * <ul>
 *   <li>{@link GatewayAccessWebFilter} — il s'exécute sur CHAQUE requête, avant
 *       tout le reste, et calcule un HMAC. C'est le seul code de ce module qui
 *       tourne systématiquement sur le fil d'entrée, donc le plus à risque.</li>
 * </ul>
 *
 * <h2>Ce qui n'est PAS exercé, et c'est délibéré</h2>
 *
 * <ul>
 *   <li>L'accès base (missions, règlement) passe par R2DBC, donc par Netty : son
 *       caractère non bloquant est celui du pilote, pas de ce module.</li>
 *   <li>Les appels pickup/geo passent par {@code WebClient} (Netty) — même
 *       raison. Kafka (order.paid, OTP, effacement) passe par reactor-kafka.</li>
 *   <li>{@code JwtAuthenticationWebFilter} analyse le jeton via jjwt : vérifier
 *       une bibliothèque testerait jjwt, pas delivery.</li>
 * </ul>
 *
 * <h2>Le contrôle négatif n'est pas une formalité</h2>
 *
 * C'est le seul test de ce fichier dont l'échec signifie « la détection est
 * morte » plutôt que « le code a régressé ».
 */
@DisplayName("delivery-service : absence d'appels bloquants (BlockHound)")
class NoBlockingCallsTest {

    private static final String SECRET = "secret-de-passerelle-pour-test";
    private static final Duration DELAI = Duration.ofSeconds(30);

    private GatewayAccessWebFilter filtre;

    /**
     * Remet les ordonnanceurs à neuf, PUIS installe BlockHound.
     *
     * <p>Reactor met l'ordonnanceur {@code parallel} en cache pour toute la JVM
     * à sa première utilisation. S'il tombe avant l'installation, le cache
     * retient des fils qui ne portent pas le marqueur {@code NonBlocking} sur
     * lequel repose la détection — et les tests passent alors pour la mauvaise
     * raison.
     */
    @BeforeAll
    static void installerBlockHound() {
        Schedulers.shutdownNow();
        BlockHound.install();
    }

    @BeforeEach
    void preparer() {
        filtre = new GatewayAccessWebFilter(new HMACSignatureUtil());
        // Hors conteneur, les @Value ne sont pas injectés : sans le secret le
        // filtre refuserait avant tout calcul, et le test mesurerait un refus
        // précoce. Le port de management reste à -1 (aucun), pour que la requête
        // suive bien le chemin de la passerelle, pas l'exemption Prometheus.
        ReflectionTestUtils.setField(filtre, "gatewaySecretKey", SECRET);
        ReflectionTestUtils.setField(filtre, "portDeManagement", -1);
    }

    /**
     * Une requête signée, construite HORS du fil réactif.
     *
     * <p>{@code UUID.randomUUID()} lit {@code /dev/random}. Appelée dans le
     * {@code Mono.defer}, elle ferait signaler à BlockHound un blocage venu du
     * TEST. En production, l'identifiant de requête est engendré par la
     * PASSERELLE et arrive dans un en-tête. L'adresse du pair TCP est forcée à
     * {@code 127.0.0.1} : le filtre exige un réseau privé comme dernier rempart.
     */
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

    /** Place une requête sur le loopback (réseau privé exigé par le filtre). */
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
    @DisplayName("Le contrôle négatif : la détection est bien armée")
    class DetectionArmee {

        @Test
        @DisplayName("un Thread.sleep sur un fil réactif est bien détecté")
        void sleepDetecte() {
            assertThatThrownBy(() ->
                    Mono.fromCallable(() -> {
                                Thread.sleep(1);
                                return "jamais atteint";
                            })
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .withFailMessage("""
                            BlockHound n'a RIEN détecté sur un Thread.sleep.

                            La détection n'est pas armée, et tous les autres cas de ce \
                            fichier passent donc sans rien mesurer. Vérifier l'ordre \
                            dans @BeforeAll : Schedulers.shutdownNow() DOIT précéder \
                            BlockHound.install().""")
                    .hasRootCauseInstanceOf(BlockingOperationError.class);
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le filtre d'accès, sur chaque requête")
    class FiltreDAcces {

        @Test
        @DisplayName("une requête signée traverse sans blocage")
        void signeeNonBloquante() {
            ServerWebExchange echange = requeteSignee("/deliveries/" + UUID.randomUUID());
            assertThatCode(() ->
                    Mono.defer(() -> filtre.filter(echange, e -> Mono.empty()))
                            .subscribeOn(Schedulers.parallel())
                            .block(DELAI))
                    .doesNotThrowAnyException();
        }

        /**
         * Le chemin du REFUS compte autant que celui du succès : il journalise
         * et écrit un corps de réponse, deux endroits où une écriture synchrone
         * passerait inaperçue.
         */
        @Test
        @DisplayName("un refus pour signature absente ne bloque pas non plus")
        void refus() {
            ServerWebExchange echange = surLoopback(
                    MockServerHttpRequest.get("/deliveries/" + UUID.randomUUID()).build());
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
