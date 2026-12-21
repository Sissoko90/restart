package com.restart.auth_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Collecte le fragment d'export d'un service source.
 *
 * <p>Appel interne de service à service : {@code GET /internal/export/
 * {subjectId}} avec le secret partagé. Même mécanisme que {@code ClientAudit} —
 * le pair TCP privé (filtre de provenance) plus le secret {@code X-Internal-
 * Secret}. Ces chemins ne sont pas routés par la passerelle.
 *
 * <p>Le plafond mémoire est relevé : un fragment d'export (commandes, avis,
 * préférences) dépasse volontiers la limite par défaut de WebClient.
 */
@Component
public class ClientSourceExport {

    static final String EN_TETE_SECRET = "X-Internal-Secret";
    private static final int PLAFOND_MEMOIRE = 16 * 1024 * 1024;

    private final WebClient webClient;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientSourceExport(@Value("${security.internal-secret:}") String secretInterne,
                              @Value("${export.timeout-seconds:20}") long delaiEnSecondes) {
        this.webClient = WebClient.builder()
                .codecs(c -> c.defaultCodecs().maxInMemorySize(PLAFOND_MEMOIRE))
                .build();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
    }

    /**
     * Le fragment du service, ou une erreur que l'orchestrateur transforme en
     * part ECHEC. On ne masque pas l'échec ici : l'archive doit dire
     * honnêtement qu'un service n'a pas répondu, plutôt que l'omettre en
     * silence.
     */
    public Mono<JsonNode> collecter(String urlDeBase, String subjectId) {
        return webClient.get()
                .uri(urlDeBase + "/internal/export/" + subjectId)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(delaiMaximal);
    }
}
