package com.restart.delivery_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.UUID;

/**
 * La fiche de COLLECTE d'une boutique, chez market-service (propriétaire de la
 * boutique).
 *
 * <h2>Appel sortant vers {@code /internal}, best-effort</h2>
 *
 * {@code GET ${market-service.url}/internal/market/boutiques/{id}}, en-tête
 * {@code X-Internal-Secret}, disjoncteur dédié — jamais par la passerelle
 * ({@code /internal/**} n'y est pas routé).
 *
 * <p>C'est délibérément best-effort : la livraison naît d'une commande DÉJÀ
 * PAYÉE. Si market est en panne, on ne perd pas la mission — on la crée sans les
 * coordonnées de collecte, et le dispatch les complétera. Une panne rend donc un
 * {@link Mono#empty()}, pas une erreur. Les coordonnées peuvent de toute façon
 * être nulles (le vendeur n'a pas encore posé son point) : l'appelant gère le nul.
 */
@Component
public class ClientMarket {

    private static final Logger log = LoggerFactory.getLogger(ClientMarket.class);

    static final String DISJONCTEUR = "market-service-boutique";
    static final String CHEMIN = "/internal/market/boutiques/{id}";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientMarket(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${market-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${market-service.timeout-seconds:3}") long delaiEnSecondes) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);

        if (this.urlDuService.isBlank()) {
            log.warn("market-service.url n'est pas configuré : les coordonnées de collecte "
                    + "ne seront pas résolues (le dispatch les complétera).");
        }
    }

    /** La fiche de collecte, ou vide si market est injoignable / mal configuré. */
    public Mono<BoutiquePickup> pickup(UUID boutiqueId) {
        if (urlDuService.isBlank() || boutiqueId == null) {
            return Mono.empty();
        }

        Mono<BoutiquePickup> appel = webClient.get()
                .uri(urlDuService + CHEMIN, boutiqueId)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(BoutiquePickup.class);

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("market-service indisponible ({}) : livraison créée sans coordonnées "
                            + "de collecte", erreur.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    /**
     * Ce que market renvoie. {@code latitude}/{@code longitude} peuvent être nuls
     * tant que le vendeur n'a pas posé son point.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BoutiquePickup(String boutiqueId, String pays, String ville,
                                 String adresse, Double latitude, Double longitude) {
    }
}
