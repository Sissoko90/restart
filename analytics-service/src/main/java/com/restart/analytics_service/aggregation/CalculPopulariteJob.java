package com.restart.analytics_service.aggregation;

import com.restart.analytics_service.entities.EvenementAnalytique;
import com.restart.analytics_service.eventcatalog.TypeEvenement;
import com.restart.analytics_service.repository.EvenementAnalytiqueRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pre-calcule les classements de popularite, HORS du chemin requete.
 *
 * <h2>Pourquoi un job et pas un calcul a la demande</h2>
 *
 * Agreger des evenements a chaque appel {@code /reco} serait lent et bloquant. On
 * calcule periodiquement (fenetre glissante), on ecrit des ZSET Redis avec TTL,
 * et la reco se contente de LIRE un classement deja pret. La lecture base, large,
 * est isolee sur {@code boundedElastic} ; l'agregation (comptages ponderes) est
 * CPU-legere.
 *
 * <h2>{@code fixedDelay} + {@code block()} : jamais de chevauchement</h2>
 *
 * Le job tourne sur le fil du planificateur (pas une EventLoop Netty) : on y
 * {@code block()} pour que {@code fixedDelay} ne relance qu'APRES la fin du cycle
 * precedent. BlockHound n'instrumente pas ce fil (il n'est pas marque
 * {@code NonBlocking}), et les lectures lourdes passent par {@code boundedElastic},
 * ou bloquer est permis.
 */
@Slf4j
@Component
public class CalculPopulariteJob {

    private static final String CLE_GLOBAL = "populaire:global";
    private static final String PREFIXE_CAT = "populaire:cat:";
    private static final String PREFIXE_ZONE = "populaire:zone:";

    private final EvenementAnalytiqueRepository evenements;
    private final ReactiveStringRedisTemplate redis;
    private final int fenetreHeures;
    private final int tailleMax;
    private final Duration ttl;

    public CalculPopulariteJob(
            EvenementAnalytiqueRepository evenements,
            ReactiveStringRedisTemplate redis,
            @Value("${analytics.popularite.fenetre-heures:168}") int fenetreHeures,
            @Value("${analytics.popularite.taille-max:100}") int tailleMax,
            @Value("${analytics.popularite.ttl-minutes:120}") long ttlMinutes) {
        this.evenements = evenements;
        this.redis = redis;
        this.fenetreHeures = fenetreHeures;
        this.tailleMax = Math.max(1, tailleMax);
        this.ttl = Duration.ofMinutes(Math.max(1, ttlMinutes));
    }

    @Scheduled(
            fixedDelayString = "${analytics.popularite.relais-ms:60000}",
            initialDelayString = "${analytics.popularite.delai-initial-ms:15000}")
    public void declencher() {
        try {
            calculer().block();
        } catch (Exception e) {
            // Un cycle rate ne doit pas tuer le planificateur : on journalise et on
            // repartira au prochain relais (les anciens classements restent servis
            // jusqu'a leur TTL).
            log.warn("Cycle de popularite interrompu : {}", e.getClass().getSimpleName());
        }
    }

    /** Exposee pour test/outillage : un cycle complet, non-bloquant en lui-meme. */
    Mono<Void> calculer() {
        LocalDateTime depuis = LocalDateTime.now().minusHours(fenetreHeures);
        return evenements.findByOccurredAtGreaterThanEqual(depuis)
                .subscribeOn(Schedulers.boundedElastic())
                .reduce(new Agregat(), (agg, e) -> {
                    agg.ajouter(e);
                    return agg;
                })
                .flatMap(this::ecrireClassements)
                .doOnSuccess(v -> log.debug("Classements de popularite rafraichis (fenetre {} h)",
                        fenetreHeures));
    }

    private Mono<Void> ecrireClassements(Agregat agg) {
        List<Mono<Void>> ecritures = new ArrayList<>();
        ecritures.add(ecrireUn(CLE_GLOBAL, agg.global));
        agg.parCategorie.forEach((cat, scores) -> ecritures.add(ecrireUn(PREFIXE_CAT + cat, scores)));
        agg.parZone.forEach((zone, scores) -> ecritures.add(ecrireUn(PREFIXE_ZONE + zone, scores)));
        return Mono.when(ecritures);
    }

    /** Reecrit un classement : purge, ajoute le top-N, pose le TTL. */
    private Mono<Void> ecrireUn(String cle, Map<UUID, Double> scores) {
        List<Map.Entry<UUID, Double>> top = scores.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                .limit(tailleMax)
                .toList();
        if (top.isEmpty()) {
            return redis.delete(cle).then();
        }
        return redis.delete(cle)
                .thenMany(Flux.fromIterable(top)
                        .concatMap(e -> redis.opsForZSet().add(cle, e.getKey().toString(), e.getValue())))
                .then(redis.expire(cle, ttl))
                .then();
    }

    /** Poids par type : un ajout panier pese plus qu'une simple vue. */
    private static double poids(String typeLibelle) {
        return TypeEvenement.parLibelle(typeLibelle).map(t -> switch (t) {
            case PRODUCT_ADDED_TO_CART -> 3.0;
            case RECOMMENDATION_CLICKED -> 2.0;
            case PRODUCT_VIEWED -> 1.0;
            case SEARCH_PERFORMED, SEARCH_NO_RESULTS -> 0.5;
        }).orElse(0.0);
    }

    /** Accumulateur en memoire d'un cycle (mutable, subscriber unique). */
    private static final class Agregat {
        final Map<UUID, Double> global = new HashMap<>();
        final Map<UUID, Map<UUID, Double>> parCategorie = new HashMap<>();
        final Map<String, Map<UUID, Double>> parZone = new HashMap<>();

        void ajouter(EvenementAnalytique e) {
            UUID produit = e.getProduitId();
            if (produit == null) {
                return; // sans produit, rien a classer (ex. SearchNoResults pur)
            }
            double p = poids(e.getType());
            if (p <= 0) {
                return;
            }
            global.merge(produit, p, Double::sum);
            if (e.getCategorieId() != null) {
                parCategorie.computeIfAbsent(e.getCategorieId(), k -> new HashMap<>())
                        .merge(produit, p, Double::sum);
            }
            if (e.getZone() != null && !e.getZone().isBlank()) {
                parZone.computeIfAbsent(e.getZone(), k -> new HashMap<>())
                        .merge(produit, p, Double::sum);
            }
        }
    }
}
