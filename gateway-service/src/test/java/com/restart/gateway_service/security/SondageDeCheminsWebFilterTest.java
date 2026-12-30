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

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Détection du sondage de chemins. On ne compte qu'un 404 sur un chemin NON
 * ROUTÉ (la signature d'un gobuster), jamais cross-site, et aussi quand le 404
 * remonte en erreur. Le 404 métier sur une route connue, le 401 et le 429 ne
 * sont pas comptés.
 */
@DisplayName("SondageDeCheminsWebFilter — bannir qui énumère les chemins")
class SondageDeCheminsWebFilterTest {

    private static final String IP = "203.0.113.9";
    /** Aucun préfixe de service ne correspond : CheminCible.serviceCible == null. */
    private static final String NON_ROUTE = "/wp-login.php";
    /** Routé vers user-service : un 404 ici est un 404 MÉTIER. */
    private static final String ROUTE = "/api/v1/users/inconnu";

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

    /** Joue le filtre : la suite pose un statut et se termine normalement. */
    private void repondre(String chemin, HttpStatus statut, String secFetchSite) {
        repondre(chemin, statut, secFetchSite, null);
    }

    /** Variante qui pose aussi un en-tête Authorization (pour le 401 porteur de jeton). */
    private void repondre(String chemin, HttpStatus statut, String secFetchSite, String authorization) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get(chemin);
        if (secFetchSite != null) {
            builder.header("Sec-Fetch-Site", secFetchSite);
        }
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        MockServerWebExchange echange = MockServerWebExchange.from(builder.build());
        filtre.filter(echange, suite -> {
            suite.getResponse().setStatusCode(statut);
            return Mono.empty();
        }).block();
    }

    @Test
    @DisplayName("un 404 sur un chemin non routé est compté comme sondage")
    void nonRouteCompte() {
        repondre(NON_ROUTE, HttpStatus.NOT_FOUND, null);
        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("un 404 MÉTIER sur une route connue n'est pas compté")
    void quatreCentQuatreMetierNeComptePas() {
        repondre(ROUTE, HttpStatus.NOT_FOUND, null);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("une requête cross-site n'est jamais comptée, même sur chemin non routé")
    void crossSiteNeComptePas() {
        repondre(NON_ROUTE, HttpStatus.NOT_FOUND, "cross-site");
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un scanner same-origin (ou sans en-tête) reste compté")
    void sameOriginCompte() {
        repondre(NON_ROUTE, HttpStatus.NOT_FOUND, "same-origin");
        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("un 200 n'est jamais compté")
    void succesNeComptePas() {
        repondre(NON_ROUTE, HttpStatus.OK, null);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 401 ANONYME sur chemin non routé est compté : c'est le scanner gobuster")
    void unAuthentifieAnonymeCompte() {
        repondre(NON_ROUTE, HttpStatus.UNAUTHORIZED, null);
        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("un 401 PORTEUR d'un en-tête Authorization n'est pas compté : jeton expiré légitime")
    void unAuthentifieAvecJetonNeComptePas() {
        repondre(NON_ROUTE, HttpStatus.UNAUTHORIZED, null, "Bearer expiré");
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 401 anonyme sur une route CONNUE n'est pas compté : session non connectée")
    void unAuthentifieSurRouteConnueNeComptePas() {
        repondre(ROUTE, HttpStatus.UNAUTHORIZED, null);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 429 n'est pas compté ici : le filtre de débit le signale déjà")
    void tropDeRequetesNeComptePas() {
        repondre(NON_ROUTE, HttpStatus.TOO_MANY_REQUESTS, null);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 404 remonté en erreur est compté, et l'erreur est réémise")
    void cheminDErreurCompteEtReemet() {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(NON_ROUTE));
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
                MockServerHttpRequest.get(NON_ROUTE));
        sansRecorder.filter(echange, suite -> {
            suite.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return Mono.empty();
        }).block();
    }
}
