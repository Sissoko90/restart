package com.restart.delivery_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.delivery_service.entities.PartenaireWebhook;
import com.restart.delivery_service.entities.WebhookEnvoi;
import com.restart.delivery_service.repository.PartenaireWebhookRepository;
import com.restart.delivery_service.repository.WebhookEnvoiRepository;
import com.restart.delivery_service.util.ValidationUrlWebhook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La configuration et l'enfilement des webhooks : une URL dangereuse est refusée
 * à la source (SSRF), et un événement n'est mis en file que si le partenaire a
 * une config ACTIVE.
 */
@DisplayName("WebhookPartenaireService — SSRF à la config, enfilement conditionnel")
class WebhookPartenaireServiceTest {

    private PartenaireWebhookRepository configs;
    private WebhookEnvoiRepository envois;
    private WebhookPartenaireService service;

    private final UUID partenaireId = UUID.randomUUID();

    @BeforeEach
    void init() {
        configs = mock(PartenaireWebhookRepository.class);
        envois = mock(WebhookEnvoiRepository.class);
        service = new WebhookPartenaireService(configs, envois,
                new ValidationUrlWebhook(), new ObjectMapper());
    }

    @Test
    @DisplayName("definir refuse une URL privée (SSRF) en 400, sans rien écrire")
    void definirRefuseUrlPrivee() {
        StepVerifier.create(service.definir(partenaireId, "https://10.0.0.1/hook"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        verify(configs, never()).save(any());
    }

    @Test
    @DisplayName("definir crée une config avec un secret sur une URL publique https")
    void definirCreeAvecSecret() {
        when(configs.findByPartenaireId(partenaireId)).thenReturn(Mono.empty());
        when(configs.save(any())).thenAnswer(inv -> {
            PartenaireWebhook c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return Mono.just(c);
        });

        StepVerifier.create(service.definir(partenaireId, "https://93.184.216.34/hook"))
                .assertNext(r -> {
                    assertThat(r.url()).isEqualTo("https://93.184.216.34/hook");
                    assertThat(r.actif()).isTrue();
                    assertThat(r.signingSecret()).isNotBlank();
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("enfiler n'écrit rien quand le partenaire n'a pas de config active")
    void enfilerSansConfigActive() {
        when(configs.findByPartenaireIdAndActifTrue(partenaireId)).thenReturn(Mono.empty());

        StepVerifier.create(service.enfiler(partenaireId, "offre.creee", Map.of("x", 1)))
                .verifyComplete();

        verify(envois, never()).save(any());
    }

    @Test
    @DisplayName("enfiler écrit un envoi A_ENVOYER quand la config est active")
    void enfilerAvecConfigActive() {
        PartenaireWebhook config = new PartenaireWebhook();
        config.setPartenaireId(partenaireId);
        config.setUrl("https://93.184.216.34/hook");
        config.setActif(true);
        when(configs.findByPartenaireIdAndActifTrue(partenaireId)).thenReturn(Mono.just(config));
        when(envois.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        StepVerifier.create(service.enfiler(partenaireId, "offre.creee", Map.of("offreId", "abc")))
                .verifyComplete();

        verify(envois).save(any(WebhookEnvoi.class));
    }

    @Test
    @DisplayName("enfiler ignore un partenaireId nul sans toucher le dépôt")
    void enfilerPartenaireNul() {
        StepVerifier.create(service.enfiler(null, "offre.creee", Map.of())).verifyComplete();
        verify(configs, never()).findByPartenaireIdAndActifTrue(any());
    }
}
