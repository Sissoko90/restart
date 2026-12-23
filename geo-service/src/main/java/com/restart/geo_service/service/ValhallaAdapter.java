package com.restart.geo_service.service;

import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.geo_service.util.Haversine;
import com.restart.geo_service.util.PolylineDecoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Adaptateur de routage sur Valhalla, avec REPLI haversine systématique.
 *
 * <h2>Pourquoi geo appelle Valhalla, et non le navigateur</h2>
 *
 * Même raison que le géocodage : le socle frontend n'a qu'un appelant réseau (la
 * passerelle), et un moteur de routage peut porter une clé ou une URL privée qui
 * reste au serveur.
 *
 * <h2>Le routage N'EST PAS sur le chemin de l'argent</h2>
 *
 * Il estime une distance et un temps (affichage, ETA, aide au dispatch). Une
 * panne de Valhalla ne doit RIEN bloquer : on retombe sur la ligne droite
 * (haversine), estimation plus courte mais jamais absente. Le frais facturé,
 * lui, reste résolu par les zones (voir {@code ZoneService}), pas par ici.
 *
 * <h2>Délai à l'intérieur, disjoncteur à l'extérieur</h2>
 *
 * Même ordre que partout dans ce dépôt : le délai borne chaque appel (sans quoi
 * le disjoncteur n'aurait aucun échec à compter), le disjoncteur évite d'attendre
 * ce délai sur CHAQUE requête quand Valhalla est durablement en panne — il ouvre
 * et sert immédiatement le repli. Les deux dégradations convergent vers la même
 * matrice haversine.
 *
 * <h2>Fournisseur optionnel, rechargeable à chaud</h2>
 *
 * {@code routage.valhalla-url} vide = aucun moteur : on sert directement
 * haversine, sans tentative réseau. {@code @RefreshScope} : un opérateur peut
 * brancher Valhalla par {@code POST /actuator/refresh} sans redémarrage.
 */
@Component
@RefreshScope
public class ValhallaAdapter implements RoutingProvider {

    private static final Logger log = LoggerFactory.getLogger(ValhallaAdapter.class);

    /** Nom d'instance du disjoncteur : une par dépendance (voir IDisjoncteurSortant). */
    static final String DISJONCTEUR = "geo-routage-valhalla";

    /** Valhalla encode ses tracés avec six décimales (1e6), non 1e5 comme Google. */
    private static final double PRECISION_VALHALLA = 1_000_000d;

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlValhalla;
    private final Duration delai;
    private final double vitesseMoyenneKmh;

    public ValhallaAdapter(
            IDisjoncteurSortant disjoncteur,
            @Value("${routage.valhalla-url:}") String urlValhalla,
            @Value("${routage.timeout-seconds:3}") long delaiSecondes,
            @Value("${routage.vitesse-moyenne-kmh:25}") double vitesseMoyenneKmh) {
        // WebClient construit en propre (geo n'expose pas de bean WebClient.Builder),
        // User-Agent GÉNÉRIQUE, sans nom de projet (politique de confidentialité).
        this.webClient = WebClient.builder()
                .defaultHeader("User-Agent", "DeliveryRouter/1.0")
                .build();
        this.disjoncteur = disjoncteur;
        this.urlValhalla = urlValhalla == null ? "" : urlValhalla.trim();
        this.delai = Duration.ofSeconds(delaiSecondes);
        this.vitesseMoyenneKmh = vitesseMoyenneKmh <= 0 ? 25.0 : vitesseMoyenneKmh;
        disjoncteur.declarer(DISJONCTEUR);
        if (this.urlValhalla.isBlank()) {
            log.info("routage.valhalla-url absent : matrices distance/temps par repli "
                    + "haversine (ligne droite, {} km/h).", this.vitesseMoyenneKmh);
        }
    }

    @Override
    public Mono<List<List<Trajet>>> matrice(List<Point> sources, List<Point> cibles) {
        // Le repli est calculé d'avance : il sert de réponse quand Valhalla est
        // absent, en panne, ou qu'une cellule n'est pas routable.
        List<List<Trajet>> repli = haversineMatrice(sources, cibles);
        if (urlValhalla.isBlank()) {
            return Mono.just(repli);
        }

        Map<String, Object> corps = Map.of(
                "sources", sources.stream().map(ValhallaAdapter::point).toList(),
                "targets", cibles.stream().map(ValhallaAdapter::point).toList(),
                "costing", "auto",
                "units", "kilometers");

        Mono<List<List<Trajet>>> appel = webClient.post()
                .uri(urlValhalla + "/sources_to_targets")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(corps)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(racine -> depuisValhalla(racine, repli));

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delai))
                .onErrorResume(erreur -> {
                    // Dégradation douce : ligne droite. Jamais une erreur qui
                    // bloque l'affichage ou le dispatch.
                    log.warn("Valhalla indisponible ({}) : repli haversine sur la matrice {}x{}",
                            erreur.getClass().getSimpleName(), sources.size(), cibles.size());
                    return Mono.just(repli);
                });
    }

    @Override
    public Mono<Itineraire> itineraire(Point origine, Point destination) {
        // Repli en ligne droite : deux points, distance haversine. Sert de réponse
        // quand Valhalla est absent, en panne, ou ne rend pas de tracé exploitable.
        Itineraire repli = itineraireRepli(origine, destination);
        if (urlValhalla.isBlank()) {
            return Mono.just(repli);
        }

        Map<String, Object> corps = Map.of(
                "locations", List.of(point(origine), point(destination)),
                "costing", "auto",
                "units", "kilometers");

        Mono<Itineraire> appel = webClient.post()
                .uri(urlValhalla + "/route")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(corps)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(racine -> depuisValhallaRoute(racine, repli));

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delai))
                .onErrorResume(erreur -> {
                    log.warn("Valhalla indisponible ({}) : repli ligne droite sur l'itinéraire",
                            erreur.getClass().getSimpleName());
                    return Mono.just(repli);
                });
    }

    private Itineraire itineraireRepli(Point origine, Point destination) {
        double km = Haversine.distanceKm(origine.lat(), origine.lng(),
                destination.lat(), destination.lng());
        double minutes = (km / vitesseMoyenneKmh) * 60.0;
        return new Itineraire(arrondi(km), arrondi(minutes), SOURCE_HAVERSINE,
                List.of(origine, destination));
    }

    /**
     * Lit la réponse {@code /route} de Valhalla : la distance et le temps dans
     * {@code trip.summary}, le tracé dans {@code trip.legs[].shape} (polyligne
     * encodée, concaténée sur toutes les étapes). Toute forme incomplète — pas de
     * résumé, pas d'étapes, ou un tracé de moins de deux points — fait retomber
     * sur le repli : on ne dessine pas une route à partir d'une réponse douteuse.
     */
    private Itineraire depuisValhallaRoute(JsonNode racine, Itineraire repli) {
        JsonNode trip = racine == null ? null : racine.get("trip");
        JsonNode summary = trip == null ? null : trip.get("summary");
        JsonNode legs = trip == null ? null : trip.get("legs");
        if (summary == null || legs == null || !legs.isArray() || legs.isEmpty()) {
            return repli;
        }
        JsonNode longueur = summary.get("length");
        JsonNode temps = summary.get("time");
        if (longueur == null || longueur.isNull() || temps == null || temps.isNull()) {
            return repli;
        }
        List<Point> geometrie = new ArrayList<>();
        for (JsonNode leg : legs) {
            JsonNode shape = leg == null ? null : leg.get("shape");
            if (shape == null || shape.isNull()) {
                continue;
            }
            for (double[] p : PolylineDecoder.decode(shape.asString(), PRECISION_VALHALLA)) {
                geometrie.add(new Point(p[0], p[1]));
            }
        }
        if (geometrie.size() < 2) {
            return repli;
        }
        return new Itineraire(arrondi(longueur.asDouble()), arrondi(temps.asDouble() / 60.0),
                SOURCE_VALHALLA, geometrie);
    }

    private static Map<String, Object> point(Point p) {
        return Map.of("lat", p.lat(), "lon", p.lng());
    }

    /**
     * Lit la grille {@code sources_to_targets} de Valhalla. Toute forme qui ne
     * correspond pas EXACTEMENT aux dimensions attendues fait retomber sur le
     * repli complet — on ne devine pas une correspondance partielle. Une cellule
     * non routable (distance/temps nuls) prend le repli de CETTE cellule.
     */
    private List<List<Trajet>> depuisValhalla(JsonNode racine, List<List<Trajet>> repli) {
        JsonNode grille = racine == null ? null : racine.get("sources_to_targets");
        if (grille == null || !grille.isArray() || grille.size() != repli.size()) {
            return repli;
        }
        List<List<Trajet>> sortie = new ArrayList<>(repli.size());
        for (int i = 0; i < grille.size(); i++) {
            JsonNode ligne = grille.get(i);
            List<Trajet> repliLigne = repli.get(i);
            if (ligne == null || !ligne.isArray() || ligne.size() != repliLigne.size()) {
                return repli;
            }
            List<Trajet> cellules = new ArrayList<>(repliLigne.size());
            for (int j = 0; j < ligne.size(); j++) {
                JsonNode cellule = ligne.get(j);
                JsonNode dist = cellule == null ? null : cellule.get("distance");
                JsonNode temps = cellule == null ? null : cellule.get("time");
                if (dist == null || dist.isNull() || temps == null || temps.isNull()) {
                    cellules.add(repliLigne.get(j));
                } else {
                    cellules.add(new Trajet(arrondi(dist.asDouble()),
                            arrondi(temps.asDouble() / 60.0), SOURCE_VALHALLA));
                }
            }
            sortie.add(cellules);
        }
        return sortie;
    }

    private List<List<Trajet>> haversineMatrice(List<Point> sources, List<Point> cibles) {
        List<List<Trajet>> out = new ArrayList<>(sources.size());
        for (Point s : sources) {
            List<Trajet> ligne = new ArrayList<>(cibles.size());
            for (Point c : cibles) {
                double km = Haversine.distanceKm(s.lat(), s.lng(), c.lat(), c.lng());
                double minutes = (km / vitesseMoyenneKmh) * 60.0;
                ligne.add(new Trajet(arrondi(km), arrondi(minutes), SOURCE_HAVERSINE));
            }
            out.add(ligne);
        }
        return out;
    }

    private static double arrondi(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
