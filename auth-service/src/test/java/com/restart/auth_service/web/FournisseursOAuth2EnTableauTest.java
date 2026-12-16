package com.restart.auth_service.web;

import com.restart.auth_service.repository.UserRepository;
import com.restart.auth_service.service.IAuthService;
import com.restart.auth_service.service.ISessionService;
import com.restart.auth_service.service.oauth2.IComptesSociauxService;
import com.restart.auth_service.service.IAlerteDeSecuriteService;
import com.restart.auth_service.service.IAppareilDeConfianceService;
import com.restart.auth_service.service.ICodeDeSecoursService;
import com.restart.auth_service.service.IConfirmationDeContactService;
import com.restart.auth_service.service.ISecondFacteurService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;

/**
 * La liste des fournisseurs OAuth2 est un TABLEAU JSON.
 *
 * <h2>Le defaut que ce test ferme</h2>
 *
 * Le controleur declarait {@code Flux<String>}. WebFlux serialise alors une
 * SUITE de chaines collees bout a bout. Mesure sur le service en marche :
 *
 * <pre>
 *   GET /api/v1/auth-sdk/oauth2/providers
 *   Content-Type: application/json;charset=UTF-8
 *
 *   googlefacebook
 * </pre>
 *
 * Pas {@code ["google","facebook"]} : {@code googlefacebook}. Un corps annonce
 * en JSON qu'aucun client ne peut analyser. {@code JSON.parse} leve, et l'ecran
 * de connexion ne pouvait donc pas savoir quels boutons afficher — il les
 * codait en dur, dont « Continuer avec Apple », alors qu'Apple n'est pas
 * configure sur cette installation.
 *
 * <h2>Pourquoi le defaut etait invisible a la relecture</h2>
 *
 * {@code Flux<T>} est la forme normale d'une collection en reactif, et c'est
 * vrai pour {@code Flux<UneClasse>} que Jackson emet en tableau. C'est le cas
 * {@code Flux<String>} qui est piege : une chaine n'a pas de delimiteur propre,
 * donc rien ne separe deux elements.
 *
 * <p>Le meme piege attend tout endpoint qui rend {@code Flux<String>},
 * {@code Flux<Integer>} ou {@code Flux<UUID>}.
 */
@DisplayName("Les fournisseurs OAuth2 sortent en tableau JSON")
class FournisseursOAuth2EnTableauTest {

    private IComptesSociauxService comptesSociaux;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        comptesSociaux = Mockito.mock(IComptesSociauxService.class);

        CompteUtilisateurController controleur = new CompteUtilisateurController(
                Mockito.mock(IAuthService.class),
                Mockito.mock(ISecondFacteurService.class),
                Mockito.mock(com.restart.auth_service.service.IMotDePasseService.class),
                Mockito.mock(com.restart.auth_service.service.IAccountLockoutService.class),
                Mockito.mock(ISessionService.class),
                Mockito.mock(IConfirmationDeContactService.class),
                comptesSociaux,
                Mockito.mock(IAppareilDeConfianceService.class),
                Mockito.mock(ICodeDeSecoursService.class),
                Mockito.mock(IAlerteDeSecuriteService.class),
                Mockito.mock(UserRepository.class));

        client = WebTestClient.bindToController(controleur).build();
    }

    @Test
    @DisplayName("deux fournisseurs donnent un tableau de deux elements")
    void tableauDeDeux() {
        Mockito.when(comptesSociaux.fournisseursDisponibles())
                .thenReturn(Flux.just("google", "facebook"));

        client.get().uri("/auth/oauth2/providers")
                .exchange()
                .expectStatus().isOk()
                // LE POINT DU TEST. Avec Flux<String>, le corps valait
                // « googlefacebook » et cette assertion de longueur echouait
                // sur un corps que jsonPath ne savait meme pas lire.
                .expectBody()
                .jsonPath("$").isArray()
                .jsonPath("$.length()").isEqualTo(2)
                .jsonPath("$[0]").isEqualTo("google")
                .jsonPath("$[1]").isEqualTo("facebook");
    }

    /**
     * Aucun fournisseur configure : un tableau VIDE, pas un corps vide.
     *
     * <p>{@code []} se parse et donne « aucun bouton a afficher ». Un corps
     * vide leve a l'analyse, et l'ecran de connexion traiterait l'absence de
     * fournisseurs comme une panne.
     */
    @Test
    @DisplayName("aucun fournisseur donne un tableau vide, pas un corps vide")
    void tableauVide() {
        Mockito.when(comptesSociaux.fournisseursDisponibles()).thenReturn(Flux.empty());

        client.get().uri("/auth/oauth2/providers")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$").isArray()
                .jsonPath("$.length()").isEqualTo(0);
    }

    /**
     * UN SEUL fournisseur, le cas qui masquait le defaut.
     *
     * <p>Avec un seul element, {@code Flux<String>} rend {@code google} — qui
     * n'est pas un tableau, mais ne ressemble pas non plus a une
     * concatenation. Un test ecrit avec un seul fournisseur aurait pu passer
     * en lisant le corps comme du texte.
     */
    @Test
    @DisplayName("un seul fournisseur donne un tableau d'un element")
    void tableauDUn() {
        Mockito.when(comptesSociaux.fournisseursDisponibles()).thenReturn(Flux.just("google"));

        client.get().uri("/auth/oauth2/providers")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$").isArray()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0]").isEqualTo("google");
    }
}
