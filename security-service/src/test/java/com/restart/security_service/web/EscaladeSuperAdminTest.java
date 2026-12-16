package com.restart.security_service.web;

import com.restart.security_service.dto.response.MaintenanceResponse;
import com.restart.security_service.dto.response.ParametreResponse;
import com.restart.security_service.service.IMaintenanceService;
import com.restart.security_service.service.IPolitiqueDeSecuriteService;
import com.restart.security_service.service.IPublicationDeLaPolitique;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.context.reactive.AnnotationConfigReactiveWebApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.config.EnableWebFlux;
import reactor.core.publisher.Mono;

import java.util.Map;

import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockUser;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity;

/**
 * L'escalade SUPER_ADMIN sur les décisions CRITIQUES, exercée par la vraie
 * {@code @PreAuthorize}.
 *
 * <h2>Ce que ce test ferme</h2>
 *
 * {@code SecurityConfig} n'ouvre {@code /security-admin/**} qu'à ADMIN ou
 * SUPER_ADMIN, sans distinction. Un simple ADMIN pouvait donc retirer
 * l'obligation de 2FA, relâcher le seuil de verrouillage ou couper un service —
 * des décisions qui désarment la plateforme entière. La garde fine vit désormais
 * sur les méthodes de contrôleur ({@code @PreAuthorize}), et c'est elle que ce
 * test exerce : méthode-sécurité réellement active, authentification simulée avec
 * le rôle voulu.
 *
 * <p>Le chemin est permis au niveau des exchanges pour que SEULE la garde de
 * méthode tranche : un refus ici vient donc bien du {@code @PreAuthorize}, pas
 * d'une règle de chemin.
 */
@DisplayName("security-admin - l'escalade SUPER_ADMIN des decisions critiques")
class EscaladeSuperAdminTest {

    private static final String CLE_CRITIQUE = "security.second-facteur-obligatoire-admin";
    private static final String CLE_COURANTE = "security.requetes-par-minute-par-ip";

    private WebTestClient client;

    @EnableWebFlux
    @EnableWebFluxSecurity
    @EnableReactiveMethodSecurity
    @TestConfiguration
    static class Config {

        @Bean
        SecurityWebFilterChain chaine(ServerHttpSecurity http) {
            // Tout est permis au niveau du chemin : seule la @PreAuthorize des
            // methodes decide. L'identite vient du mutateur mockUser.
            return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                    .authorizeExchange(e -> e.anyExchange().permitAll())
                    .build();
        }

        // Controleurs declares en @Bean pour qu'ils soient PROXYFIES par la
        // methode-securite (un singleton enregistre a la main ne le serait pas,
        // et @PreAuthorize resterait inerte).
        @Bean
        IPolitiqueDeSecuriteService politiqueService() {
            IPolitiqueDeSecuriteService mock = Mockito.mock(IPolitiqueDeSecuriteService.class);
            Mockito.when(mock.changer(Mockito.anyString(), Mockito.anyString(), Mockito.anyString()))
                    .thenReturn(Mono.just(new ParametreResponse()));
            return mock;
        }

        @Bean
        IMaintenanceService maintenanceService() {
            IMaintenanceService mock = Mockito.mock(IMaintenanceService.class);
            Mockito.when(mock.ouvrir(Mockito.any(), Mockito.anyString()))
                    .thenReturn(Mono.just(new MaintenanceResponse()));
            return mock;
        }

        @Bean
        IPublicationDeLaPolitique publication() {
            IPublicationDeLaPolitique mock = Mockito.mock(IPublicationDeLaPolitique.class);
            Mockito.when(mock.publierLaPolitique()).thenReturn(Mono.empty());
            Mockito.when(mock.publierLaMaintenance()).thenReturn(Mono.empty());
            return mock;
        }

        @Bean
        PolitiqueDeSecuriteController politiqueController(
                IPolitiqueDeSecuriteService s, IPublicationDeLaPolitique p) {
            return new PolitiqueDeSecuriteController(s, p);
        }

        @Bean
        MaintenanceController maintenanceController(
                IMaintenanceService s, IPublicationDeLaPolitique p) {
            return new MaintenanceController(s, p);
        }
    }

    @BeforeEach
    void setUp() {
        var contexte = new AnnotationConfigReactiveWebApplicationContext();
        contexte.register(Config.class);
        contexte.refresh();

        client = WebTestClient.bindToApplicationContext(contexte)
                .apply(springSecurity())
                .configureClient()
                .build();
    }

    private WebTestClient avecRole(String role) {
        return client.mutateWith(mockUser("11111111-1111-1111-1111-111111111111").roles(role));
    }

    // ==================================================================
    @Nested
    @DisplayName("Parametre de politique CRITIQUE")
    class PolitiqueCritique {

        @Test
        @DisplayName("un simple ADMIN est REFUSE (403)")
        void adminRefuse() {
            avecRole("ADMIN").put().uri("/security-admin/politique/" + CLE_CRITIQUE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("valeur", "true"))
                    .exchange()
                    .expectStatus().isForbidden();
        }

        @Test
        @DisplayName("un SUPER_ADMIN passe (200)")
        void superAdminPasse() {
            avecRole("SUPER_ADMIN").put().uri("/security-admin/politique/" + CLE_CRITIQUE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("valeur", "true"))
                    .exchange()
                    .expectStatus().isOk();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Parametre de politique COURANT")
    class PolitiqueCourante {

        @Test
        @DisplayName("un simple ADMIN garde la main (200)")
        void adminPasse() {
            avecRole("ADMIN").put().uri("/security-admin/politique/" + CLE_COURANTE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("valeur", "100"))
                    .exchange()
                    .expectStatus().isOk();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Ouverture d'une fenetre de maintenance")
    class Maintenance {

        @Test
        @DisplayName("un simple ADMIN est REFUSE (403) : couper un service est critique")
        void adminRefuse() {
            avecRole("ADMIN").post().uri("/security-admin/maintenance")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("service", "auth-service", "message", "Maintenance"))
                    .exchange()
                    .expectStatus().isForbidden();
        }

        @Test
        @DisplayName("un SUPER_ADMIN passe (200)")
        void superAdminPasse() {
            avecRole("SUPER_ADMIN").post().uri("/security-admin/maintenance")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("service", "auth-service", "message", "Maintenance"))
                    .exchange()
                    .expectStatus().isOk();
        }
    }
}
