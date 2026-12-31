package com.restart.auth_service.export;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Dépose l'archive d'export dans media-service et en obtient un lien signé.
 *
 * <p><b>Pourquoi media, et non la base d'auth.</b> L'archive est pleine de
 * données personnelles. La poser dans la base relationnelle d'auth en ferait une
 * copie durable, exactement ce que le registre (qui n'en porte aucune) évite.
 * media-service la range dans un stockage d'objets, sous un préfixe {@code
 * exports/}, et la sert au navigateur par une URL signée directe (MinIO) à
 * échéance courte — le binaire ne transite jamais par la passerelle.
 */
@Component
public class ClientArchiveMedia {

    static final String EN_TETE_SECRET = "X-Internal-Secret";
    private static final int PLAFOND_MEMOIRE = 16 * 1024 * 1024;

    private final WebClient webClient;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientArchiveMedia(@Value("${media-service.url:http://localhost:8087}") String urlDuService,
                              @Value("${security.internal-secret:}") String secretInterne,
                              @Value("${media-service.timeout-seconds:10}") long delaiEnSecondes) {
        this.webClient = WebClient.builder()
                .codecs(c -> c.defaultCodecs().maxInMemorySize(PLAFOND_MEMOIRE))
                .build();
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
    }

    /** Dépose l'archive et retourne son chemin de stockage. */
    public Mono<String> televerser(String subjectId, byte[] archive) {
        return webClient.post()
                .uri(urlDuService + "/internal/media/export/" + subjectId)
                .header(EN_TETE_SECRET, secretInterne)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(archive)
                .retrieve()
                .bodyToMono(StockageReponse.class)
                .timeout(delaiMaximal)
                .map(StockageReponse::storagePath);
    }

    /** Un lien signé frais vers l'archive déjà déposée. À échéance courte. */
    public Mono<String> signer(String chemin) {
        return webClient.post()
                .uri(urlDuService + "/internal/media/export/lien")
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(new DemandeLien(chemin))
                .retrieve()
                .bodyToMono(LienReponse.class)
                .timeout(delaiMaximal)
                .map(LienReponse::url);
    }

    /** Doit correspondre à {@code InternalMediaExportController.StockageReponse}. */
    private record StockageReponse(String storagePath) {
    }

    /** Doit correspondre à {@code InternalMediaExportController.DemandeLien}. */
    private record DemandeLien(String chemin) {
    }

    /** Doit correspondre à {@code InternalMediaExportController.LienReponse}. */
    private record LienReponse(String url) {
    }
}
