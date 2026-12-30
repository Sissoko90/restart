package com.restart.gateway_service.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Détection du sondage de chemins : une rafale de 403/404 nourrit l'enregistreur
 * de violations, qui bannit l'IP. Le 401 et le 429 sont volontairement exclus
 * (jeton expiré légitime, et débit déjà compté ailleurs).
 */
@DisplayName("SondageDeCheminsWebFilter — bannir qui énumère les chemins")
class SondageDeCheminsWebFilterTest {

    private static final String IP = "203.0.113.9";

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

    /** Exécute le filtre sur une réponse de statut donné et attend la fin. */
    private void repondreAvec(HttpStatus statut) {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/admin/secret-devine"));
        filtre.filter(echange, suite -> {
            suite.getResponse().setStatusCode(statut);
            return Mono.empty();
        }).block();
    }

    @Test
    @DisplayName("un 404 est compté comme sondage")
    void quatreCentQuatreCompte() {
        repondreAvec(HttpStatus.NOT_FOUND);
        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("un 403 est compté comme sondage")
    void quatreCentTroisCompte() {
        repondreAvec(HttpStatus.FORBIDDEN);
        verify(recorder).enregistrer(eq(IP), eq(SondageDeCheminsWebFilter.MOTIF));
    }

    @Test
    @DisplayName("un 200 n'est jamais compté")
    void succesNeComptePas() {
        repondreAvec(HttpStatus.OK);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 401 n'est pas compté par défaut : un jeton expiré légitime en produit")
    void unAuthentifieNeComptePas() {
        repondreAvec(HttpStatus.UNAUTHORIZED);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("un 429 n'est pas compté ici : le filtre de débit le signale déjà")
    void tropDeRequetesNeComptePas() {
        repondreAvec(HttpStatus.TOO_MANY_REQUESTS);
        verify(recorder, never()).enregistrer(org.mockito.Mockito.any(), org.mockito.Mockito.any());
    }

    @Test
    @DisplayName("sans enregistreur, le filtre laisse simplement passer")
    void sansEnregistreurPassePlat() {
        SondageDeCheminsWebFilter sansRecorder = new SondageDeCheminsWebFilter(resolveur);
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/admin/x"));
        // Ne doit pas lever : le filtre rend Mono.empty() quand il n'a rien à signaler.
        sansRecorder.filter(echange, suite -> {
            suite.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return Mono.empty();
        }).block();
    }
}
