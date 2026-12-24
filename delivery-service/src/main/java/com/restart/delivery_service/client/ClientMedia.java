package com.restart.delivery_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.delivery_service.exception.DeliveryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Le coffre à documents (media-service) : il dit si un compte a déposé une liste
 * de pièces. delivery porte la POLITIQUE (quelles pièces un partenaire doit
 * fournir) ; media n'est que le coffre.
 *
 * <h2>Appel sortant vers {@code /internal}, FAIL-CLOSED</h2>
 *
 * {@code POST ${media-service.url}/internal/media/pieces-completes}, en-tête
 * {@code X-Internal-Secret}, disjoncteur dédié — jamais par la passerelle.
 *
 * <p>Contrairement à la fiche de collecte (best-effort), ce contrôle est un
 * <b>garde-fou</b> : il décide si une adhésion peut être approuvée. Une panne de
 * media ne doit donc PAS laisser passer l'approbation comme si les pièces étaient
 * complètes — ce serait rendre « obligatoire » contournable par une panne. Une
 * erreur ou une configuration absente lève {@link DeliveryException#dependanceIndisponible}
 * (503) : l'admin réessaiera, l'adhésion reste en attente.
 */
@Component
public class ClientMedia {

    private static final Logger log = LoggerFactory.getLogger(ClientMedia.class);

    static final String DISJONCTEUR = "media-service-pieces";
    static final String CHEMIN = "/internal/media/pieces-completes";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientMedia(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${media-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${media-service.timeout-seconds:3}") long delaiEnSecondes) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);

        if (this.urlDuService.isBlank()) {
            log.warn("media-service.url n'est pas configuré : le contrôle des pièces "
                    + "obligatoires refusera toute approbation (fail-closed).");
        }
    }

    /**
     * Les pièces manquantes parmi {@code types} pour ce compte. Fail-closed : une
     * panne (ou une URL absente) lève 503, jamais un verdict « complet » par
     * défaut.
     */
    public Mono<PiecesVerdict> piecesManquantes(String userId, List<String> types) {
        if (urlDuService.isBlank()) {
            return Mono.error(DeliveryException.dependanceIndisponible("media-service (non configuré)"));
        }

        Mono<PiecesVerdict> appel = webClient.post()
                .uri(urlDuService + CHEMIN)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(Map.of("userId", userId, "types", types))
                .retrieve()
                .bodyToMono(PiecesVerdict.class);

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("media-service indisponible ({}) : approbation partenaire refusée "
                            + "(fail-closed)", erreur.getClass().getSimpleName());
                    return Mono.error(DeliveryException.dependanceIndisponible("media-service"));
                });
    }

    /** Ce que media renvoie : complétude et liste des types encore manquants. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PiecesVerdict(boolean complet, List<String> manquantes) {
    }
}
