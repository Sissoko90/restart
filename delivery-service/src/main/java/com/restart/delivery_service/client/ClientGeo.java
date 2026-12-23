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
    static final String DISJONCTEUR_MATRICE = "geo-service-matrice";
    static final String CHEMIN = "/internal/geo/livraison";
    static final String CHEMIN_MATRICE = "/internal/geo/matrice";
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
        disjoncteur.declarer(DISJONCTEUR_MATRICE);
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

    /**
     * Estime le trajet routier d'un point d'origine (position du livreur) vers la
     * destination : distance, durée (minutes) et source du calcul. C'est la base
     * de l'ETA du suivi temps réel (P3). Best-effort : vide si geo est injoignable,
     * mal configuré, ou si une coordonnée manque — pas d'ETA plutôt qu'un ETA faux.
     *
     * <p>Une matrice 1×1 ({@code POST /internal/geo/matrice}) : on envoie une seule
     * origine et une seule destination, on lit l'unique cellule {@code trajets[0][0]}.
     */
    public Mono<EstimationTrajet> trajet(Double origineLat, Double origineLng,
                                         Double destLat, Double destLng) {
        if (urlDuService.isBlank()
                || origineLat == null || origineLng == null || destLat == null || destLng == null) {
            return Mono.empty();
        }

        MatriceRequete corps = new MatriceRequete(
                java.util.List.of(new Point(origineLat, origineLng)),
                java.util.List.of(new Point(destLat, destLng)));

        Mono<EstimationTrajet> appel = webClient.post()
                .uri(urlDuService + CHEMIN_MATRICE)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(corps)
                .retrieve()
                .bodyToMono(MatriceReponse.class)
                .mapNotNull(MatriceReponse::premiereCellule);

        return disjoncteur.proteger(DISJONCTEUR_MATRICE, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("geo-service indisponible ({}) : ETA non estimé",
                            erreur.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    /** Une estimation de trajet routier : ce dont l'ETA a besoin. */
    public record EstimationTrajet(double distanceKm, double dureeMinutes, String source) {
    }

    /** Ce que geo rend sur {@code /internal/geo/livraison} (on n'en lit que la distance). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReponseGeo(boolean desservi, BigDecimal fraisLivraison, String devise,
                              String mode, BigDecimal distanceKm) {
    }

    /** Le corps envoyé à {@code /internal/geo/matrice} (mêmes noms que le contrat geo). */
    private record MatriceRequete(java.util.List<Point> origines, java.util.List<Point> destinations) {
    }

    private record Point(double lat, double lng) {
    }

    /** Ce que geo rend sur {@code /internal/geo/matrice} : on ne lit que la cellule [0][0]. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MatriceReponse(java.util.List<java.util.List<Cellule>> trajets) {

        EstimationTrajet premiereCellule() {
            if (trajets == null || trajets.isEmpty()
                    || trajets.get(0) == null || trajets.get(0).isEmpty()) {
                return null;
            }
            Cellule c = trajets.get(0).get(0);
            return c == null ? null : new EstimationTrajet(c.distanceKm(), c.dureeMinutes(), c.source());
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Cellule(double distanceKm, double dureeMinutes, String source) {
    }
}
