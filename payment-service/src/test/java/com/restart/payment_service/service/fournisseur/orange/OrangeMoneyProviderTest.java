package com.restart.payment_service.service.fournisseur.orange;

import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.payment_service.entity.Payment;
import com.restart.payment_service.enums.CodeErreurPaiement;
import com.restart.payment_service.enums.StatutPaiement;
import com.restart.payment_service.exception.PaiementException;
import com.restart.payment_service.exception.ReferenceUniqueDejaVueException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Orange Web Pay, sans réseau réel : le {@link WebClient} est bâti sur un
 * {@link ExchangeFunction} simulé qui rend des réponses Orange canoniques.
 *
 * <p>On vérifie ce qui FAIT la sûreté du fournisseur : le token est mis en cache
 * (pas un appel OAuth par paiement), les refus métier d'Orange sont traduits sans
 * ouvrir le disjoncteur, l'{@code order_id} déjà vu (1204) remonte comme signal de
 * réessai, et les statuts Orange sont correctement mappés.
 */
@DisplayName("payment-service - le fournisseur Orange Money")
class OrangeMoneyProviderTest {

    private static final String OAUTH_URL = "http://orange.test/oauth/v3/token";
    private static final String WEBPAY_BASE = "http://orange.test/webpay";

    /** Disjoncteur transparent : on teste le fournisseur, pas le mécanisme commun. */
    private static final IDisjoncteurSortant PASSE_PLAT = new IDisjoncteurSortant() {
        @Override
        public <T> Mono<T> proteger(String nom, Mono<T> appel) {
            return appel;
        }

        @Override
        public void declarer(String nom) {
            // rien
        }
    };

    private static ClientResponse json(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private OrangeMoneyProvider provider(ExchangeFunction ef) {
        WebClient client = WebClient.builder().exchangeFunction(ef).build();
        OrangeMoneyProvider provider = new OrangeMoneyProvider(client, PASSE_PLAT);
        ReflectionTestUtils.setField(provider, "oauthUrl", OAUTH_URL);
        ReflectionTestUtils.setField(provider, "webpayBaseUrl", WEBPAY_BASE);
        ReflectionTestUtils.setField(provider, "basicAuth", "BASIC==");
        ReflectionTestUtils.setField(provider, "merchantKey", "MK-123");
        ReflectionTestUtils.setField(provider, "deviseParDefaut", "XOF");
        ReflectionTestUtils.setField(provider, "returnUrl", "http://front/retour");
        ReflectionTestUtils.setField(provider, "cancelUrl", "http://front/annule");
        ReflectionTestUtils.setField(provider, "notifUrl", "http://gw/notif");
        ReflectionTestUtils.setField(provider, "timeoutSeconds", 5L);
        return provider;
    }

    private Payment paiement() {
        return Payment.builder()
                .id(UUID.randomUUID())
                .commandeId("CMD-1")
                .referenceUnique("CMD-1-abc")
                .montant(BigDecimal.valueOf(5000))
                .devise("XOF")
                .statut(StatutPaiement.INITIEE.name())
                .build();
    }

    // ==================================================================
    @Test
    @DisplayName("le token OAuth est récupéré UNE fois puis réutilisé (cache)")
    void tokenMisEnCache() {
        AtomicInteger appelsToken = new AtomicInteger();
        ExchangeFunction ef = routeur(appelsToken,
                req -> json(HttpStatus.OK,
                        "{\"status\":201,\"pay_token\":\"PT\",\"payment_url\":\"http://pay\",\"notif_token\":\"NT\"}"),
                null);
        OrangeMoneyProvider provider = provider(ef);
        Payment p = paiement();

        StepVerifier.create(provider.initier(p)).expectNextCount(1).verifyComplete();
        StepVerifier.create(provider.initier(p)).expectNextCount(1).verifyComplete();

        // Deux initiations, mais un seul appel OAuth : le token a été réutilisé.
        assertThat(appelsToken.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("initier enrichit le paiement (pay_token, payment_url, notif_token, INITIEE)")
    void initierEnrichit() {
        ExchangeFunction ef = routeur(new AtomicInteger(),
                req -> json(HttpStatus.OK,
                        "{\"status\":201,\"pay_token\":\"PT\",\"payment_url\":\"http://pay/x\",\"notif_token\":\"NT\"}"),
                null);
        OrangeMoneyProvider provider = provider(ef);

        StepVerifier.create(provider.initier(paiement()))
                .assertNext(p -> {
                    assertThat(p.getPayToken()).isEqualTo("PT");
                    assertThat(p.getPaymentUrl()).isEqualTo("http://pay/x");
                    assertThat(p.getNotifToken()).isEqualTo("NT");
                    assertThat(p.getStatut()).isEqualTo(StatutPaiement.INITIEE.name());
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("un refus Orange 1202 (clé marchande) devient INITIATION_REFUSEE, pas une indisponibilité")
    void refusMetier1202() {
        ExchangeFunction ef = routeur(new AtomicInteger(),
                req -> json(HttpStatus.BAD_REQUEST, "{\"code\":1202,\"message\":\"Invalid merchant key\"}"),
                null);
        OrangeMoneyProvider provider = provider(ef);

        StepVerifier.create(provider.initier(paiement()))
                .expectErrorSatisfies(e -> {
                    assertThat(e).isInstanceOf(PaiementException.class);
                    assertThat(((PaiementException) e).getCode())
                            .isEqualTo(CodeErreurPaiement.INITIATION_REFUSEE);
                })
                .verify();
    }

    @Test
    @DisplayName("un order_id déjà vu (Orange 1204) remonte comme signal de réessai")
    void orderIdDejaVu1204() {
        ExchangeFunction ef = routeur(new AtomicInteger(),
                req -> json(HttpStatus.BAD_REQUEST, "{\"code\":1204,\"message\":\"Order Already exists\"}"),
                null);
        OrangeMoneyProvider provider = provider(ef);

        StepVerifier.create(provider.initier(paiement()))
                .expectError(ReferenceUniqueDejaVueException.class)
                .verify();
    }

    @Test
    @DisplayName("verifierStatut mappe SUCCESS -> REUSSIE")
    void statutSuccess() {
        ExchangeFunction ef = routeur(new AtomicInteger(), null,
                req -> json(HttpStatus.OK, "{\"status\":\"SUCCESS\",\"txnid\":\"TX1\"}"));
        OrangeMoneyProvider provider = provider(ef);

        StepVerifier.create(provider.verifierStatut(paiement()))
                .expectNext(StatutPaiement.REUSSIE)
                .verifyComplete();
    }

    @Test
    @DisplayName("mapperStatut couvre tous les statuts Orange, PENDING/inconnu -> EN_ATTENTE")
    void mappageStatuts() {
        assertThat(OrangeMoneyProvider.mapperStatut("SUCCESS")).isEqualTo(StatutPaiement.REUSSIE);
        assertThat(OrangeMoneyProvider.mapperStatut("FAILED")).isEqualTo(StatutPaiement.ECHOUEE);
        assertThat(OrangeMoneyProvider.mapperStatut("EXPIRED")).isEqualTo(StatutPaiement.EXPIREE);
        assertThat(OrangeMoneyProvider.mapperStatut("INITIATED")).isEqualTo(StatutPaiement.INITIEE);
        assertThat(OrangeMoneyProvider.mapperStatut("PENDING")).isEqualTo(StatutPaiement.EN_ATTENTE);
        assertThat(OrangeMoneyProvider.mapperStatut("???")).isEqualTo(StatutPaiement.EN_ATTENTE);
        assertThat(OrangeMoneyProvider.mapperStatut(null)).isEqualTo(StatutPaiement.EN_ATTENTE);
    }

    @Test
    @DisplayName("la langue arabe bascule en 'en' (Orange ne connaît que fr/en)")
    void langueArabeVersEn() {
        Payment ar = paiement();
        ar.setLang("ar");
        assertThat(OrangeMoneyProvider.langOrange(ar)).isEqualTo("en");

        Payment sansLang = paiement();
        assertThat(OrangeMoneyProvider.langOrange(sansLang)).isEqualTo("fr");

        Payment en = paiement();
        en.setLang("en");
        assertThat(OrangeMoneyProvider.langOrange(en)).isEqualTo("en");
    }

    // ------------------------------------------------------------------
    // Routeur d'ExchangeFunction : token puis webpayment/transactionstatus.
    // ------------------------------------------------------------------
    private ExchangeFunction routeur(AtomicInteger appelsToken,
                                     Function<Object, ClientResponse> surWebpayment,
                                     Function<Object, ClientResponse> surStatut) {
        return request -> {
            String path = request.url().getPath();
            if (path.endsWith("/token")) {
                appelsToken.incrementAndGet();
                return Mono.just(json(HttpStatus.OK,
                        "{\"access_token\":\"TK\",\"token_type\":\"Bearer\",\"expires_in\":\"3600\"}"));
            }
            if (path.endsWith("/webpayment") && surWebpayment != null) {
                return Mono.just(surWebpayment.apply(null));
            }
            if (path.endsWith("/transactionstatus") && surStatut != null) {
                return Mono.just(surStatut.apply(null));
            }
            return Mono.just(json(HttpStatus.NOT_FOUND, "{}"));
        };
    }
}
