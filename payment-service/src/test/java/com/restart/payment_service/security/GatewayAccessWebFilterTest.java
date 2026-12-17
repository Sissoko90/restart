package com.restart.payment_service.security;

import com.restart.commons.security.HMACSignatureUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le filtre d'accès de payment-service, exercé au niveau de la couche HTTP.
 *
 * <p>Le symptôme que ce dépôt a appris à craindre est « pas de test de la
 * chaîne HTTP » : la compilation prouve le câblage, pas le comportement. On
 * vérifie donc qu'une sonde passe sans signature, qu'un chemin métier est
 * refusé en 403 sans signature de passerelle, et que le contrôle de réseau
 * porte sur le pair TCP et non sur un en-tête {@code X-Client-Ip} forgeable.
 */
@DisplayName("payment-service - le filtre d'acces de la passerelle")
class GatewayAccessWebFilterTest {

    private static final String SECRET = "secret-de-test-pour-la-signature-hmac";
    private static final String PAIR_INTERNE = "10.0.0.5";
    private static final String PAIR_EXTERNE = "203.0.113.7";

    private final GatewayAccessWebFilter filtre = creerFiltre(SECRET);

    private static GatewayAccessWebFilter creerFiltre(String secret) {
        var f = new GatewayAccessWebFilter(new HMACSignatureUtil());
        ReflectionTestUtils.setField(f, "gatewaySecretKey", secret);
        return f;
    }

    private record Resultat(HttpStatus statut, boolean transmise) {
    }

    private Resultat jouer(String chemin, String pair, boolean signee, String enTeteIpForge) {
        var constructeur = MockServerHttpRequest
                .method(HttpMethod.GET, URI.create(chemin))
                .remoteAddress(new InetSocketAddress(pair, 54321));

        if (signee) {
            String horodatage = String.valueOf(System.currentTimeMillis());
            String idRequete = UUID.randomUUID().toString();
            var hmac = new HMACSignatureUtil();
            String donnees = hmac.buildSignatureData(horodatage, chemin, "GET", idRequete);
            constructeur = constructeur
                    .header("X-Gateway-Timestamp", horodatage)
                    .header("X-Gateway-Request-Id", idRequete)
                    .header("X-Gateway-Signature", hmac.generateSignature(SECRET, donnees));
        }
        if (enTeteIpForge != null) {
            constructeur = constructeur.header("X-Client-Ip", enTeteIpForge);
        }

        MockServerWebExchange echange = MockServerWebExchange.from(constructeur.build());
        AtomicBoolean transmise = new AtomicBoolean(false);
        WebFilterChain chaine = e -> {
            transmise.set(true);
            return Mono.empty();
        };

        filtre.filter(echange, chaine).block();

        var brut = echange.getResponse().getStatusCode();
        return new Resultat(brut == null ? null : HttpStatus.resolve(brut.value()),
                transmise.get());
    }

    // ==================================================================
    @Nested
    @DisplayName("Les sondes passent sans signature")
    class Sondes {

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "/actuator/health", "/actuator/health/readiness",
                "/actuator/info"
        })
        @DisplayName("Consul atteint sa sonde de sante")
        void sondesPassent(String chemin) {
            assertThat(jouer(chemin, PAIR_EXTERNE, false, null).transmise())
                    .withFailMessage("la sonde %s est refusee : Consul croira le "
                            + "service mort", chemin)
                    .isTrue();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "/actuator/env", "/actuator/loggers", "/actuator/httptrace",
                "/actuator/heapdump", "/actuator", "/actuator/prometheus"
        })
        @DisplayName("le reste d'actuator exige la signature")
        void resteDActuatorProtege(String chemin) {
            assertThat(jouer(chemin, PAIR_EXTERNE, false, null).transmise())
                    .withFailMessage("%s est exempte de signature : env rend la "
                            + "configuration, loggers permet d'ecrire les niveaux, "
                            + "httptrace rend les dernieres requetes, prometheus "
                            + "fuite la topologie des routes", chemin)
                    .isFalse();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les chemins metier exigent la passerelle")
    class CheminsMetier {

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"/payments/providers", "/admin/payments/providers",
                "/admin/payments/providers/ORANGE_MONEY"})
        @DisplayName("sans signature, refuse en 403")
        void sansSignatureRefuse(String chemin) {
            Resultat r = jouer(chemin, PAIR_INTERNE, false, null);

            assertThat(r.transmise())
                    .withFailMessage("%s a traverse le filtre SANS signature de "
                            + "passerelle : l'appel direct au port fonctionne, et la "
                            + "passerelle n'est plus la seule porte", chemin)
                    .isFalse();
            assertThat(r.statut()).isEqualTo(HttpStatus.FORBIDDEN);
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"/payments/providers", "/admin/payments/providers",
                "/admin/payments/providers/ORANGE_MONEY"})
        @DisplayName("avec une signature valide depuis un reseau prive, passe")
        void signatureValidePasse(String chemin) {
            assertThat(jouer(chemin, PAIR_INTERNE, true, null).transmise())
                    .withFailMessage("%s est refuse malgre une signature valide : le "
                            + "service devient injoignable PAR la passerelle", chemin)
                    .isTrue();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le controle de reseau porte sur le pair TCP")
    class ControleDeReseau {

        @Test
        @DisplayName("un en-tete X-Client-Ip forge ne fait pas passer pour interne")
        void enTeteForgeNeSuffitPas() {
            Resultat r = jouer("/payments/providers", PAIR_EXTERNE, true, "10.0.0.1");

            assertThat(r.transmise())
                    .withFailMessage("un appelant externe est passe en posant "
                            + "X-Client-Ip: 10.0.0.1. Le controle de reseau lit un "
                            + "en-tete que l'appelant choisit, donc il ne protege rien.")
                    .isFalse();
            assertThat(r.statut()).isEqualTo(HttpStatus.FORBIDDEN);
        }

        @Test
        @DisplayName("un pair externe est refuse meme avec une signature valide")
        void pairExterneRefuse() {
            assertThat(jouer("/payments/providers", PAIR_EXTERNE, true, null).transmise())
                    .isFalse();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("La documentation : signature exigee, jeton non")
    class Documentation {

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"/v3/api-docs", "/swagger-ui/index.html", "/webjars/x.png"})
        @DisplayName("non signee, elle est refusee")
        void nonSigneeRefusee(String chemin) {
            assertThat(jouer(chemin, PAIR_EXTERNE, false, null).transmise())
                    .withFailMessage("%s est lisible sans signature : la documentation "
                            + "decrit toute la surface d'API et devient accessible en "
                            + "attaquant le port du service en direct", chemin)
                    .isFalse();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"/v3/api-docs", "/swagger-ui/index.html"})
        @DisplayName("signee, elle passe")
        void signeePasse(String chemin) {
            assertThat(jouer(chemin, PAIR_INTERNE, true, null).transmise()).isTrue();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Sans secret configure, tout est refuse")
    class SansSecret {

        @Test
        @DisplayName("un secret vide ferme le service au lieu de l'ouvrir")
        void secretVideFermeTout() {
            var sansSecret = creerFiltre("");
            MockServerWebExchange echange = MockServerWebExchange.from(
                    MockServerHttpRequest.method(HttpMethod.GET, URI.create("/payments/providers"))
                            .remoteAddress(new InetSocketAddress(PAIR_INTERNE, 54321))
                            .build());
            AtomicBoolean transmise = new AtomicBoolean(false);
            sansSecret.filter(echange, e -> {
                transmise.set(true);
                return Mono.empty();
            }).block();

            assertThat(transmise.get())
                    .withFailMessage("un secret de passerelle vide laisse passer : le "
                            + "service serait ouvert par une variable d'environnement "
                            + "oubliee")
                    .isFalse();
        }
    }
}
