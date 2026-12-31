package com.restart.auth_service.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Consigne un CHANGEMENT DE RÔLE au journal d'audit (user-service).
 *
 * <p>Les rôles vivent dans auth-service, mais le journal d'audit est central
 * dans user-service. auth y écrit donc via l'endpoint interne
 * {@code POST /internal/users/audit}. Best-effort absolu : une écriture d'audit
 * ratée ne doit jamais annuler l'attribution ou le retrait déjà effectué.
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

    public ClientAudit(@Value("${user-service.url:}") String urlDuService,
                       @Value("${security.internal-secret:}") String secretInterne,
                       @Value("${user-service.timeout-seconds:3}") long delaiEnSecondes) {
        // On construit le WebClient nous-mêmes (pas de dépendance à un bean
        // WebClient.Builder, absent dans ce service).
        this.webClient = WebClient.create();
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
    }

    /** Consigne un changement de rôle (adminId = sub de l'auteur, userId = cible). */
    public Mono<Void> consignerRole(String adminId, String userId, String details) {
        if (urlDuService.isBlank()) {
            return Mono.empty();
        }
        Corps corps = new Corps(adminId, "ROLE_CHANGE", "USER", userId, details);
        return webClient.post()
                .uri(urlDuService + CHEMIN)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(corps)
                .retrieve()
                .toBodilessEntity()
                .timeout(delaiMaximal)
                .doOnError(e -> log.warn("Audit du changement de role non consigne ({})",
                        e.getClass().getSimpleName()))
                .onErrorResume(e -> Mono.empty())
                .then();
    }

    /** Doit correspondre aux champs d'{@code AuditLogCreateDTO} de user-service. */
    private record Corps(String adminId, String actionType, String entityType,
                         String entityId, String actionDetails) {
    }
}
