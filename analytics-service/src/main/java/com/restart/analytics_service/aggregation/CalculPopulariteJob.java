package com.restart.analytics_service.aggregation;

import com.restart.analytics_service.client.ClientCatalogueMarket;
import com.restart.analytics_service.client.ClientCatalogueMarket.CarteProduit;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /** Ecritures Redis simultanees par cycle (concurrence bornee, pas toutes d'un coup). */
    private static final int CONCURRENCE_ECRITURE = 4;

    private final EvenementAnalytiqueRepository evenements;
    private final ReactiveStringRedisTemplate redis;
    private final ClientCatalogueMarket market;
    private final int fenetreHeures;
    private final int tailleMax;
    private final int maxDimensions;
    private final int maxProduitsCategorises;
    private final Duration ttl;

    public CalculPopulariteJob(
            EvenementAnalytiqueRepository evenements,
            ReactiveStringRedisTemplate redis,
            ClientCatalogueMarket market,
            @Value("${analytics.popularite.fenetre-heures:168}") int fenetreHeures,
            @Value("${analytics.popularite.taille-max:100}") int tailleMax,
            @Value("${analytics.popularite.ttl-minutes:120}") long ttlMinutes,
            @Value("${analytics.popularite.max-dimensions:200}") int maxDimensions,
            @Value("${analytics.popularite.max-produits-categorises:600}") int maxProduitsCategorises) {
        this.evenements = evenements;
        this.redis = redis;
        this.market = market;
        this.fenetreHeures = fenetreHeures;
        this.tailleMax = Math.max(1, tailleMax);
        this.maxDimensions = Math.max(1, maxDimensions);
        this.maxProduitsCategorises = Math.max(1, maxProduitsCategorises);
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
        // La categorie d'un classement est DERIVEE du produit chez market, jamais
        // celle (non fiable) portee par l'evenement : un client ne peut donc pas
        // ranger un produit dans une categorie qui n'est pas la sienne. Resolution
        // hors chemin requete, par lots, avec repli (market injoignable -> pas de
        // classement par categorie ce cycle, le global et les zones tiennent).
        return parCategorieDerivee(agg).flatMap(parCategorie -> {
            Map<UUID, Set<String>> sujetsParCategorie =
                    sujetsParCategorie(parCategorie, agg.sujetsParProduit);
            List<Mono<Void>> ecritures = new ArrayList<>();
            ecritures.add(ecrireUn(CLE_GLOBAL, agg.global));
            // Cap du nombre de dimensions ecrites par cycle. La zone vient
            // d'evenements clients : sans borne, un flot de valeurs distinctes
            // creerait autant de classements (cles Redis). On garde les dimensions
            // suivies par le plus de SUJETS DISTINCTS ; les autres retombent par TTL.
            dimensionsRetenues(parCategorie, sujetsParCategorie).forEach(e ->
                    ecritures.add(ecrireUn(PREFIXE_CAT + e.getKey(), e.getValue())));
            dimensionsRetenues(agg.parZone, agg.sujetsParZone).forEach(e ->
                    ecritures.add(ecrireUn(PREFIXE_ZONE + e.getKey(), e.getValue())));
            // Ecritures a concurrence bornee, pas toutes lancees d'un coup.
            return Flux.fromIterable(ecritures).flatMap(m -> m, CONCURRENCE_ECRITURE).then();
        });
    }

    /**
     * Classements par categorie, la categorie etant celle que market attribue au
     * produit (pas celle de l'evenement). On ne resout que les produits les plus
     * populaires (plafond {@code maxProduitsCategorises}), par lots de 200 (la
     * limite du contrat {@code /produits/visibles}). Un produit sans carte (market
     * injoignable, produit invisible) n'est simplement pas classe par categorie.
     */
    private Mono<Map<UUID, Map<UUID, Double>>> parCategorieDerivee(Agregat agg) {
        List<UUID> produits = agg.global.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                .limit(maxProduitsCategorises)
                .map(Map.Entry::getKey)
                .toList();
        if (produits.isEmpty()) {
            return Mono.just(Map.of());
        }
        return Flux.fromIterable(enLots(produits, 200))
                .concatMap(lot -> market.cartesVisibles(null, lot))
                .flatMapIterable(cartes -> cartes)
                .filter(c -> c != null && c.id() != null && c.categorieId() != null)
                .collectList()
                .map(cartes -> {
                    Map<UUID, Map<UUID, Double>> parCategorie = new HashMap<>();
                    for (CarteProduit c : cartes) {
                        Double score = agg.global.get(c.id());
                        if (score == null) {
                            continue;
                        }
                        parCategorie.computeIfAbsent(c.categorieId(), k -> new HashMap<>())
                                .put(c.id(), score);
                    }
                    return parCategorie;
                });
    }

    /** Sujets distincts d'une categorie = union des sujets de ses produits. */
    private static Map<UUID, Set<String>> sujetsParCategorie(
            Map<UUID, Map<UUID, Double>> parCategorie,
            Map<UUID, Set<String>> sujetsParProduit) {
        Map<UUID, Set<String>> resultat = new HashMap<>();
        parCategorie.forEach((categorie, produits) -> {
            Set<String> sujets = resultat.computeIfAbsent(categorie, k -> new HashSet<>());
            produits.keySet().forEach(produit -> {
                Set<String> sujetsDuProduit = sujetsParProduit.get(produit);
                if (sujetsDuProduit != null) {
                    sujets.addAll(sujetsDuProduit);
                }
            });
        });
        return resultat;
    }

    /** Decoupe une liste en lots d'au plus {@code taille} elements. */
    private static <T> List<List<T>> enLots(List<T> source, int taille) {
        List<List<T>> lots = new ArrayList<>();
        for (int i = 0; i < source.size(); i += taille) {
            lots.add(source.subList(i, Math.min(i + taille, source.size())));
        }
        return lots;
    }

    /**
     * Les {@code maxDimensions} dimensions suivies par le plus de sujets DISTINCTS.
     *
     * <p>Classer par score cumule laissait un seul sujet hisser sa dimension en
     * touchant beaucoup de produits (gaming par etalement, que la dedup par
     * (sujet, produit, type) ne coupe pas). Le nombre de sujets distincts, lui,
     * ne peut pas etre gonfle par un seul compte : une zone suivie par une seule
     * personne reste en bas, meme avec un gros score, et n'evince pas une zone
     * suivie par beaucoup de monde.
     */
    private <K> List<Map.Entry<K, Map<UUID, Double>>> dimensionsRetenues(
            Map<K, Map<UUID, Double>> parDimension,
            Map<K, Set<String>> sujetsParDimension) {
        return parDimension.entrySet().stream()
                .sorted(Comparator.<Map.Entry<K, Map<UUID, Double>>>comparingInt(
                                e -> nbSujets(sujetsParDimension, e.getKey()))
                        .reversed())
                .limit(maxDimensions)
                .toList();
    }

    /** Nombre de sujets distincts d'une dimension (0 si aucun sujet identifie). */
    private static <K> int nbSujets(Map<K, Set<String>> sujetsParDimension, K cle) {
        Set<String> sujets = sujetsParDimension.get(cle);
        return sujets == null ? 0 : sujets.size();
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
        final Map<String, Map<UUID, Double>> parZone = new HashMap<>();

        /**
         * Sujets DISTINCTS par produit et par zone : sert a classer les dimensions
         * pour le cap, a la place du score cumule. Une dimension touchee par un
         * seul sujet, meme sur beaucoup de produits, ne doit pas evincer une
         * dimension suivie par beaucoup de monde. Les sujets par CATEGORIE se
         * deduisent de ceux par produit une fois la categorie resolue chez market.
         */
        final Map<UUID, Set<String>> sujetsParProduit = new HashMap<>();
        final Map<String, Set<String>> sujetsParZone = new HashMap<>();

        /**
         * Dedup par sujet, sur la fenetre : un meme sujet (pseudonyme) ne compte
         * qu'UNE fois par (produit, type). Sans cela, repeter le meme evenement
         * — vue, ajout panier, clic — gonflerait le score a volonte, et comme le
         * score pilote le classement, un seul compte consentant pourrait dominer
         * la popularite. La granularite est le TYPE (une vue ET un ajout panier du
         * meme sujet comptent chacun une fois, avec leur poids respectif).
         */
        private final Set<String> contributionsVues = new HashSet<>();

        void ajouter(EvenementAnalytique e) {
            UUID produit = e.getProduitId();
            if (produit == null) {
                return; // sans produit, rien a classer (ex. SearchNoResults pur)
            }
            double p = poids(e.getType());
            if (p <= 0) {
                return;
            }
            if (!contributionNouvelle(e, produit)) {
                return; // doublon du meme sujet sur (produit, type) : deja compte
            }
            String sujet = e.getSujetPseudonyme();
            global.merge(produit, p, Double::sum);
            if (sujet != null) {
                sujetsParProduit.computeIfAbsent(produit, k -> new HashSet<>()).add(sujet);
            }
            // La categorie n'est PAS lue sur l'evenement (non fiable) : elle sera
            // derivee du produit chez market apres le cycle.
            if (e.getZone() != null && !e.getZone().isBlank()) {
                parZone.computeIfAbsent(e.getZone(), k -> new HashMap<>())
                        .merge(produit, p, Double::sum);
                if (sujet != null) {
                    sujetsParZone.computeIfAbsent(e.getZone(), k -> new HashSet<>())
                            .add(sujet);
                }
            }
        }

        /**
         * La contribution (sujet, produit, type) est-elle nouvelle sur ce cycle ?
         *
         * <p>Un sujet nul (evenement anonyme, hors increment 1) n'est pas
         * attribuable : faute de pouvoir le dedupliquer, il est compte tel quel.
         * Ce cas n'existe pas aujourd'hui (l'ingestion est authentifiee) ; quand
         * les evenements anonymes arriveront, il faudra une autre cle (session).
         */
        private boolean contributionNouvelle(EvenementAnalytique e, UUID produit) {
            String sujet = e.getSujetPseudonyme();
            if (sujet == null) {
                return true;
            }
            return contributionsVues.add(sujet + '|' + produit + '|' + e.getType());
        }
    }
}
