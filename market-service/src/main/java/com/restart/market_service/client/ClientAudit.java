package com.restart.market_service.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Consigne une décision de modération au JOURNAL D'AUDIT (user-service).
 *
 * <p>Le journal d'audit n'était alimenté que par l'authentification ; les
 * décisions de modération (approuver/rejeter/suspendre une boutique, un article,
 * un avis) n'y laissaient aucune trace. On les y écrit maintenant, via
 * l'endpoint interne {@code POST /internal/users/audit}.
 *
 * <p>Best-effort ABSOLU : une écriture d'audit qui échoue ne doit JAMAIS annuler
 * la décision déjà prise. Toute erreur est avalée.
 */
@Component
public class ClientAudit {

    private static final Logger log = LoggerFactory.getLogger(ClientAudit.class);

    static final String CHEMIN = "/internal/users/audit";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientAudit(WebClient.Builder constructeurWebClient,
                       @Value("${user-service.url:}") String urlDuService,
                       @Value("${security.internal-secret:}") String secretInterne,
                       @Value("${user-service.timeout-seconds:3}") long delaiEnSecondes) {
        this.webClient = constructeurWebClient.build();
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
    }

    /**
     * Consigne une décision de modération. {@code adminId} = le sub de l'auteur,
     * {@code entityType} = BOUTIQUE/PRODUIT/AVIS, {@code details} = le sens de la
     * décision et l'éventuel motif.
     */
    public Mono<Void> consignerModeration(String adminId, String entityType,
                                          String entityId, String details) {
        if (urlDuService.isBlank()) {
            return Mono.empty();
        }
        Corps corps = new Corps(adminId, "MODERATE", entityType, entityId, details);
        return webClient.post()
                .uri(urlDuService + CHEMIN)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(corps)
                .retrieve()
                .toBodilessEntity()
                .timeout(delaiMaximal)
                .doOnError(e -> log.warn("Audit de modération non consigné ({})",
                        e.getClass().getSimpleName()))
                .onErrorResume(e -> Mono.empty())
                .then();
    }

    /** Doit correspondre aux champs d'{@code AuditLogCreateDTO} de user-service. */
    private record Corps(String adminId, String actionType, String entityType,
                         String entityId, String actionDetails) {
    }
}
