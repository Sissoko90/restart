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
    static final String DISJONCTEUR_ITINERAIRE = "geo-service-itineraire";
    static final String CHEMIN = "/internal/geo/livraison";
    static final String CHEMIN_MATRICE = "/internal/geo/matrice";
    static final String CHEMIN_ITINERAIRE = "/internal/geo/itineraire";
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
        disjoncteur.declarer(DISJONCTEUR_ITINERAIRE);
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

    /**
     * Les trajets routiers de PLUSIEURS origines (positions des livreurs candidats)
     * vers UNE destination (le point de collecte) : une matrice N×1. Sert à classer
     * le dispatch par TEMPS ROUTIER réel plutôt qu'à vol d'oiseau. Rend un
     * {@link EstimationTrajet} par origine, dans le MÊME ordre que {@code origines}
     * (cellule {@code [i][0]}), {@code null} là où geo n'a pas su calculer.
     *
     * <p>Best-effort : liste VIDE si geo est injoignable, mal configuré, ou si la
     * liste d'origines est vide. L'appelant retombe alors sur la distance directe —
     * un dispatch sans temps routier reste un dispatch, pas un échec.
     */
    public Mono<java.util.List<EstimationTrajet>> trajetsVers(java.util.List<double[]> origines,
                                                              double destLat, double destLng) {
        if (urlDuService.isBlank() || origines == null || origines.isEmpty()) {
            return Mono.just(java.util.List.of());
        }

        java.util.List<Point> pts = origines.stream()
                .map(o -> new Point(o[0], o[1]))
                .toList();
        MatriceRequete corps = new MatriceRequete(pts, java.util.List.of(new Point(destLat, destLng)));

        Mono<java.util.List<EstimationTrajet>> appel = webClient.post()
                .uri(urlDuService + CHEMIN_MATRICE)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(corps)
                .retrieve()
                .bodyToMono(MatriceReponse.class)
                .map(MatriceReponse::premiereColonne);

        return disjoncteur.proteger(DISJONCTEUR_MATRICE, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("geo-service indisponible ({}) : temps routier non estimé pour le dispatch",
                            erreur.getClass().getSimpleName());
                    return Mono.just(java.util.List.of());
                });
    }

    /**
     * L'itinéraire routier d'un point d'origine (position du livreur) vers la
     * destination : distance, durée, source ET le TRACÉ à dessiner. C'est ce que
     * la carte de suivi affiche comme « route à suivre ». Best-effort : vide si geo
     * est injoignable, mal configuré, ou si une coordonnée manque.
     *
     * <p>{@code GET /internal/geo/itineraire}, en-tête interne, disjoncteur dédié.
     * geo rend toujours un tracé d'au moins deux points (la route, ou le segment
     * droit en repli) — on ne le reconstruit pas ici.
     */
    public Mono<EstimationItineraire> itineraire(Double origineLat, Double origineLng,
                                                 Double destLat, Double destLng) {
        if (urlDuService.isBlank()
                || origineLat == null || origineLng == null || destLat == null || destLng == null) {
            return Mono.empty();
        }

        String uri = UriComponentsBuilder.fromUriString(urlDuService + CHEMIN_ITINERAIRE)
                .queryParam("origLat", origineLat)
                .queryParam("origLng", origineLng)
                .queryParam("destLat", destLat)
                .queryParam("destLng", destLng)
                .toUriString();

        Mono<EstimationItineraire> appel = webClient.get()
                .uri(uri)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(ItineraireReponse.class)
                .mapNotNull(ItineraireReponse::versEstimation);

        return disjoncteur.proteger(DISJONCTEUR_ITINERAIRE, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("geo-service indisponible ({}) : itinéraire non tracé",
                            erreur.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    /** Une estimation de trajet routier : ce dont l'ETA a besoin. */
    public record EstimationTrajet(double distanceKm, double dureeMinutes, String source) {
    }

    /** Un itinéraire tracé : distance, durée, source, et la géométrie du chemin. */
    public record EstimationItineraire(double distanceKm, double dureeMinutes, String source,
                                       java.util.List<PointGeo> geometrie) {
    }

    /** Un point du tracé (WGS84). */
    public record PointGeo(double lat, double lng) {
    }

    /** Ce que geo rend sur {@code /internal/geo/itineraire}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ItineraireReponse(double distanceKm, double dureeMinutes, String source,
                                     java.util.List<PointGeo> geometrie) {

        EstimationItineraire versEstimation() {
            java.util.List<PointGeo> trace = geometrie == null ? java.util.List.of() : geometrie;
            return new EstimationItineraire(distanceKm, dureeMinutes, source, trace);
        }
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

        /**
         * La première COLONNE : une estimation par ligne (origine), lue en
         * {@code [i][0]}. Alignée sur l'ordre des origines envoyées ; {@code null}
         * pour une ligne absente ou vide. Rend une liste vide si geo n'a rien
         * renvoyé — l'appelant retombe sur le vol d'oiseau.
         */
        java.util.List<EstimationTrajet> premiereColonne() {
            if (trajets == null || trajets.isEmpty()) {
                return java.util.List.of();
            }
            java.util.List<EstimationTrajet> colonne = new java.util.ArrayList<>(trajets.size());
            for (java.util.List<Cellule> ligne : trajets) {
                Cellule c = (ligne == null || ligne.isEmpty()) ? null : ligne.get(0);
                colonne.add(c == null ? null
                        : new EstimationTrajet(c.distanceKm(), c.dureeMinutes(), c.source()));
            }
            return colonne;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Cellule(double distanceKm, double dureeMinutes, String source) {
    }
}
