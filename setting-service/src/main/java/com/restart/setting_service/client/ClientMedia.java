package com.restart.setting_service.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Signe des documents media (images de bannière, hero de thème) → liens signés.
 *
 * <p>Version ALLÉGÉE (pas de disjoncteur) : la bannière/le hero ne sont qu'un
 * ornement. Fail-open total — si media-service ne répond pas, la carte est vide
 * et {@code liensSignes} rend une carte vide, jamais une erreur. On ne stocke
 * jamais le binaire ici : seulement la référence, signée à la lecture.
 */
@Component
public class ClientMedia {

    private static final Logger log = LoggerFactory.getLogger(ClientMedia.class);

    static final String CHEMIN = "/internal/media/liens";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    @SuppressWarnings("unchecked")
    private static final Class<Map<String, String>> CARTE = (Class<Map<String, String>>) (Class<?>) Map.class;

    private final WebClient webClient;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientMedia(@Value("${media-service.url:http://localhost:8087}") String urlDuService,
                       @Value("${security.internal-secret:}") String secretInterne,
                       @Value("${media-service.timeout-seconds:5}") long delaiEnSecondes) {
        // On construit le WebClient nous-mêmes : le bean WebClient.Builder n'est
        // pas exposé dans ce service, et un simple client suffit ici.
        this.webClient = WebClient.create();
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
    }

    /** Les liens signés pour une liste d'identifiants de document. Carte vide = aucun. */
    public Mono<Map<String, String>> liensSignes(List<String> documentIds) {
        if (urlDuService.isBlank() || documentIds == null || documentIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        return webClient.post()
                .uri(urlDuService + CHEMIN)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(new Demande(documentIds))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, reponse -> Mono.empty())
                .bodyToMono(CARTE)
                .timeout(delaiMaximal)
                .defaultIfEmpty(Map.of())
                .onErrorResume(erreur -> {
                    log.warn("Liens media non obtenus ({}) : affichage sans image",
                            erreur.getClass().getSimpleName());
                    return Mono.just(Map.of());
                });
    }

    /** Doit correspondre à {@code InternalMediaController.Demande} de media-service. */
    private record Demande(List<String> documentIds) {
    }
}
