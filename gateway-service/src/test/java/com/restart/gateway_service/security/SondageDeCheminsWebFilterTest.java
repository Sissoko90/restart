package com.restart.gateway_service.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Map;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Détection du sondage de chemins. On ne compte qu'un 404 sur un chemin NON
 * ROUTÉ émis par un client RÉELLEMENT AUTHENTIFIÉ (attribut de claims validés
 * posé par {@link JwtWebFilter}) : ce seul signal n'est pas forçable
 * cross-origin. Le 404 anonyme (chemin {@code permitAll} non routé), le 404
 * métier sur une route connue, le 401 et le 429 ne sont jamais comptés.
 */
@DisplayName("SondageDeCheminsWebFilter — bannir qui énumère les chemins")
class SondageDeCheminsWebFilterTest {

    private static final String IP = "203.0.113.9";
    /** Aucun préfixe de service ne correspond : CheminCible.serviceCible == null. */
    private static final String NON_ROUTE = "/wp-login.php";
    /** Routé vers user-service : un 404 ici est un 404 MÉTIER. */
    private static final String ROUTE = "/api/v1/users/inconnu";
    /** Chemins permitAll NON routés : un 404 ici est ANONYME, donc forçable. */
    private static final String DOCS_NON_ROUTE = "/v3/api-docs/x";
    private static final String ACTUATOR_NON_ROUTE = "/actuator/health/x";

    private ClientIpResolver resolveur;
    private SecurityViolationRecorder recorder;
    private SondageDeCheminsWebFilter filtre;

    @BeforeEach
    void setUp() {
        resolveur = mock(ClientIpResolver.class);
        when(resolveur.resolve(org.mockito.Mockito.any())).thenReturn(IP);
        recorder = mock(SecurityViolationRecorder.class);
        when(recorder.enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any()))
                .thenReturn(Mono.empty());
        filtre = new SondageDeCheminsWebFilter(resolveur).avecEnregistreur(recorder);
    }

    /**
     * Joue le filtre : la suite pose un statut et se termine normalement. Un
     * échange AUTHENTIFIÉ — on pose l'attribut de claims validés que JwtWebFilter
     * laisse après avoir vérifié le jeton.
     */
    private void repondre(String chemin, HttpStatus statut) {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(chemin).build());
        echange.getAttributes().put(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE, Map.of("sub", "u1"));
        filtre.filter(echange, suite -> {
            suite.getResponse().setStatusCode(statut);
            return Mono.empty();
        }).block();
    }

    /** Joue le filtre pour un échange ANONYME : aucun attribut de claims validés. */
    private void repondreAnonyme(String chemin, HttpStatus statut) {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(chemin).build());
        filtre.filter(echange, suite -> {
            suite.getResponse().setStatusCode(statut);
            return Mono.empty();
        }).block();
    }

    @Test
    @DisplayName("un 404 authentifié sur un chemin non routé est compté comme sondage")
    void nonRouteAuthentifieCompte() {
        repondre(NON_ROUTE, HttpStatus.NOT_FOUND);
        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("un 404 ANONYME sur un chemin non routé n'est pas compté : forçable cross-origin")
    void nonRouteAnonymeNeComptePas() {
        // Sans jeton validé, c'est précisément le signal qu'un attaquant peut
        // forcer depuis le navigateur d'une victime (<img src=...>).
        repondreAnonyme(NON_ROUTE, HttpStatus.NOT_FOUND);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 404 anonyme sur /v3/api-docs/x (permitAll non routé) n'est pas compté")
    void docsAnonymeNeComptePas() {
        repondreAnonyme(DOCS_NON_ROUTE, HttpStatus.NOT_FOUND);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 404 anonyme sur /actuator/health/x (permitAll non routé) n'est pas compté")
    void actuatorAnonymeNeComptePas() {
        repondreAnonyme(ACTUATOR_NON_ROUTE, HttpStatus.NOT_FOUND);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 404 MÉTIER sur une route connue n'est pas compté")
    void quatreCentQuatreMetierNeComptePas() {
        repondre(ROUTE, HttpStatus.NOT_FOUND);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("Sec-Fetch-Site: cross-site n'exempte PAS : en-tête client forgeable par un scanner")
    void croisSiteAuthentifieEstQuandMemeCompte() {
        // Sec-Fetch-Site est posé par le client ; un scanner authentifié (curl,
        // gobuster — pas un navigateur) le forgerait pour s'exempter. On compte
        // donc malgré lui : la victime forcée reste protégée par la garde de
        // claims validés, pas par cet en-tête.
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(NON_ROUTE).header("Sec-Fetch-Site", "cross-site").build());
        echange.getAttributes().put(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE, Map.of("sub", "u1"));
        filtre.filter(echange, suite -> {
            suite.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return Mono.empty();
        }).block();
        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("un 200 n'est jamais compté")
    void succesNeComptePas() {
        repondre(NON_ROUTE, HttpStatus.OK);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 401 n'est JAMAIS compté : forçable cross-origin, ferait bannir une victime")
    void unAuthentifieJamaisCompte() {
        // Même sur un chemin non routé : c'est précisément le signal qu'un
        // attaquant pourrait forcer depuis le navigateur d'une victime.
        repondreAnonyme(NON_ROUTE, HttpStatus.UNAUTHORIZED);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 401 reste exclu même si la configuration le liste")
    void unAuthentifieExcluMemeSiConfigure() {
        SondageDeCheminsWebFilter avec401 = new SondageDeCheminsWebFilter(resolveur)
                .avecEnregistreur(recorder)
                .avecStatuts(java.util.Set.of(401, 404));
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(NON_ROUTE).build());
        echange.getAttributes().put(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE, Map.of("sub", "u1"));
        avec401.filter(echange, suite -> {
            suite.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return Mono.empty();
        }).block();
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 429 n'est pas compté ici : le filtre de débit le signale déjà")
    void tropDeRequetesNeComptePas() {
        repondre(NON_ROUTE, HttpStatus.TOO_MANY_REQUESTS);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 404 authentifié remonté en erreur est compté, et l'erreur est réémise")
    void cheminDErreurCompteEtReemet() {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(NON_ROUTE).build());
        echange.getAttributes().put(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE, Map.of("sub", "u1"));
        ResponseStatusException erreur = new ResponseStatusException(HttpStatus.NOT_FOUND);

        StepVerifier.create(filtre.filter(echange, suite -> Mono.error(erreur)))
                .expectErrorMatches(e -> e == erreur)
                .verify();

        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("sans enregistreur, le filtre laisse simplement passer")
    void sansEnregistreurPassePlat() {
        SondageDeCheminsWebFilter sansRecorder = new SondageDeCheminsWebFilter(resolveur);
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(NON_ROUTE).build());
        echange.getAttributes().put(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE, Map.of("sub", "u1"));
        sansRecorder.filter(echange, suite -> {
            suite.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return Mono.empty();
        }).block();
    }
}
