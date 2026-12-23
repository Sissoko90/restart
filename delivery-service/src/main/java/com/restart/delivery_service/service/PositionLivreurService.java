package com.restart.delivery_service.service;

import com.restart.delivery_service.util.Distance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * La position courante de CHAQUE livreur, pour classer le dispatch par proximité.
 *
 * <h2>Une position par livreur, pas par mission</h2>
 *
 * {@code SuiviService} garde la position liée à UNE mission (le colis en route) ;
 * ce service garde la position du LIVREUR lui-même, qu'il soit en course ou
 * disponible. C'est elle qui permet, à l'affectation, de préférer le livreur le
 * plus proche du point de collecte. L'appli livreur la transmet périodiquement
 * (voir {@code POST /deliveries/livreurs/moi/position}).
 *
 * <h2>Clé éphémère plutôt que set Redis GEO</h2>
 *
 * On range la position sous {@code delivery:livreur:pos:{id}} avec un TTL court
 * ({@code position-fraicheur-secondes}), PAS dans un set Redis GEO. Un set GEO
 * n'a pas de TTL par membre : la position d'un livreur qui coupe son appli y
 * resterait indéfiniment — un classement sur une position d'il y a une heure est
 * une fausse précision, et garder une localisation nominative sans fin est un
 * problème de données personnelles. Une clé à TTL est FRAÎCHE par construction
 * (absente = livreur hors ligne, aucun bonus) et s'efface d'elle-même. Les
 * candidats au dispatch sont déjà filtrés en base (actif, capacité, type) : on
 * n'a pas besoin d'un index spatial pour les retrouver, seulement de leur
 * distance au point de collecte, calculée localement (haversine, {@link Distance}).
 *
 * <h2>Portée vérifiée AILLEURS</h2>
 *
 * Simple dépôt : aucune règle d'accès ici. {@code LivraisonService} résout le
 * livreur depuis le jeton avant d'écrire ; le dispatch ne lit que des
 * identifiants de livreurs déjà retenus comme candidats.
 */
@Service
public class PositionLivreurService {

    private static final Logger log = LoggerFactory.getLogger(PositionLivreurService.class);

    private static final String PREFIXE = "delivery:livreur:pos:";

    private final ReactiveStringRedisTemplate redis;
    private final Duration fraicheur;

    public PositionLivreurService(ReactiveStringRedisTemplate redis,
                                  @Value("${delivery.dispatch.position-fraicheur-secondes:120}") long fraicheurSecondes) {
        this.redis = redis;
        this.fraicheur = Duration.ofSeconds(Math.max(1, fraicheurSecondes));
    }

    /**
     * Enregistre la position courante d'un livreur, avec un TTL : passé ce délai
     * sans nouveau signalement, le livreur est considéré hors ligne et ne reçoit
     * plus de bonus de proximité. Format compact {@code "lat,lng"} ({@code .}
     * décimal, indépendant de la locale) : deux nombres suffisent au classement.
     */
    public Mono<Void> signaler(UUID livreurId, double latitude, double longitude) {
        String valeur = latitude + "," + longitude;
        return redis.opsForValue().set(cle(livreurId), valeur, fraicheur).then();
    }

    /**
     * Les distances (mètres, à vol d'oiseau) du point de collecte à chaque livreur
     * dont la position est FRAÎCHE. Un livreur sans position récente est absent de
     * la carte rendue — l'appelant le traite alors comme « proximité inconnue »
     * (pas de bonus), jamais comme exclu. Les positions illisibles sont ignorées.
     */
    public Mono<Map<UUID, Double>> distancesDepuis(double collecteLat, double collecteLng,
                                                   Collection<UUID> livreurIds) {
        if (livreurIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        return Flux.fromIterable(livreurIds)
                .flatMap(id -> redis.opsForValue().get(cle(id))
                        .mapNotNull(this::coordonnees)
                        .map(c -> Distance.haversineMetres(collecteLat, collecteLng, c[0], c[1]))
                        // Une distance non finie (coordonnée aberrante) est écartée
                        // ici : elle ne doit pas entrer dans le classement et le
                        // fausser. Le livreur est alors « proximité inconnue ».
                        .filter(Double::isFinite)
                        .map(distance -> Map.entry(id, distance)))
                .collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    /** {@code "lat,lng"} → {@code [lat, lng]}, ou null si illisible (ignoré, pas d'erreur). */
    private double[] coordonnees(String valeur) {
        String[] parts = valeur.split(",");
        if (parts.length != 2) {
            return null;
        }
        try {
            return new double[] {Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim())};
        } catch (NumberFormatException e) {
            // On ne journalise pas la valeur (coordonnées = donnée personnelle).
            log.warn("Position de livreur illisible : {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private String cle(UUID livreurId) {
        return PREFIXE + livreurId;
    }
}
