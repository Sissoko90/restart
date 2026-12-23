package com.restart.delivery_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * La distance boutique → destination, chez geo-service.
 *
 * <h2>Best-effort, pour l'ESTIMATION — jamais pour le prix</h2>
 *
 * Le tarif client est déjà calculé par geo au passage en caisse et porté par
 * {@code order.paid} : delivery ne le recalcule pas. Ce client ne sert qu'à
 * ESTIMER la distance (affichage, aide au dispatch). Une panne rend un
 * {@link Mono#empty()} : on crée la mission sans estimation plutôt que de la
 * perdre. {@code GET ${geo-service.url}/internal/geo/livraison}, en-tête interne,
 * disjoncteur dédié.
 */
@Component
public class ClientGeo {

    private static final Logger log = LoggerFactory.getLogger(ClientGeo.class);

    static final String DISJONCTEUR = "geo-service-livraison";
    static final String CHEMIN = "/internal/geo/livraison";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientGeo(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${geo-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${geo-service.timeout-seconds:3}") long delaiEnSecondes) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);
    }

    /**
     * Estime la distance de collecte à destination, en mètres. Vide si geo est
     * injoignable, mal configuré, ou si une coordonnée manque.
     */
    public Mono<Long> distanceMetres(String paysCode, Double lat, Double lng,
                                     Double origineLat, Double origineLng) {
        if (urlDuService.isBlank() || paysCode == null || lat == null || lng == null) {
            return Mono.empty();
        }

        String uri = UriComponentsBuilder.fromUriString(urlDuService + CHEMIN)
                .queryParam("paysCode", paysCode)
                .queryParam("lat", lat)
                .queryParam("lng", lng)
                .queryParamIfPresent("origineLat", java.util.Optional.ofNullable(origineLat))
                .queryParamIfPresent("origineLng", java.util.Optional.ofNullable(origineLng))
                .toUriString();

        Mono<Long> appel = webClient.get()
                .uri(uri)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(ReponseGeo.class)
                .mapNotNull(r -> r.distanceKm() == null ? null
                        : r.distanceKm().multiply(BigDecimal.valueOf(1000))
                            .setScale(0, java.math.RoundingMode.HALF_UP).longValueExact());

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("geo-service indisponible ({}) : distance non estimée",
                            erreur.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    /** Ce que geo rend sur {@code /internal/geo/livraison} (on n'en lit que la distance). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReponseGeo(boolean desservi, BigDecimal fraisLivraison, String devise,
                              String mode, BigDecimal distanceKm) {
    }
}
