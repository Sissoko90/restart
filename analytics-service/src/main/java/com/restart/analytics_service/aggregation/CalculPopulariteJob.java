package com.restart.analytics_service.aggregation;

import com.restart.analytics_service.client.ClientProjectionMarket;
import com.restart.analytics_service.client.ClientProjectionMarket.ProjectionCategories;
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
    private final ClientProjectionMarket projection;
    private final int fenetreHeures;
    private final int tailleMax;
    private final int maxDimensions;
    private final int maxProduitsCategorises;
    private final int maxProduitsParSujet;
    private final Duration ttl;

    public CalculPopulariteJob(
            EvenementAnalytiqueRepository evenements,
            ReactiveStringRedisTemplate redis,
            ClientProjectionMarket projection,
            @Value("${analytics.popularite.fenetre-heures:168}") int fenetreHeures,
            @Value("${analytics.popularite.taille-max:100}") int tailleMax,
            @Value("${analytics.popularite.ttl-minutes:120}") long ttlMinutes,
            @Value("${analytics.popularite.max-dimensions:200}") int maxDimensions,
            @Value("${analytics.popularite.max-produits-categorises:600}") int maxProduitsCategorises,
            @Value("${analytics.popularite.max-produits-par-sujet:200}") int maxProduitsParSujet) {
        this.evenements = evenements;
        this.redis = redis;
        this.projection = projection;
        this.fenetreHeures = fenetreHeures;
        this.tailleMax = Math.max(1, tailleMax);
        this.maxDimensions = Math.max(1, maxDimensions);
        this.maxProduitsCategorises = Math.max(1, maxProduitsCategorises);
        this.maxProduitsParSujet = Math.max(1, maxProduitsParSujet);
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
                .reduce(new Agregat(maxProduitsParSujet), (agg, e) -> {
                    agg.ajouter(e);
                    return agg;
                })
                .flatMap(this::ecrireClassements)
                .doOnSuccess(v -> log.debug("Classements de popularite rafraichis (fenetre {} h)",
                        fenetreHeures));
    }

    private Mono<Void> ecrireClassements(Agregat agg) {
        // Candidats du cycle : les produits suivis par le plus de SUJETS DISTINCTS
        // (score en departage), plafonnes. On valide ces candidats chez market,
        // puis on ne classe QUE l'ensemble valide — global, zones et categories.
        List<UUID> candidats = candidats(agg);
        if (candidats.isEmpty()) {
            // Fenetre vide : effacer la cle globale (ancien classement perime) ;
            // zones et categories retombent par TTL. Aucun appel market inutile.
            return ecrireUn(CLE_GLOBAL, Map.of());
        }
        return projection.categoriesParIds(candidats).flatMap(proj -> {
            // Filtre d'EXISTENCE : un UUID forge par un client (produit inexistant)
            // n'est pas rendu par market -> il est ecarte de tous les classements.
            // Si market est injoignable (proj indisponible), on NE filtre PAS (on
            // garde les candidats) plutot que de tout vider : la reco revalide la
            // visibilite a la lecture, et analytics n'est jamais critique.
            Set<UUID> valides = proj.disponible()
                    ? retenir(candidats, proj.existants())
                    : new HashSet<>(candidats);

            Map<UUID, Double> global = filtrer(agg.global, valides);
            Map<String, Map<UUID, Double>> parZone = filtrerZones(agg.parZone, valides);
            // Categorie DERIVEE du produit chez market (jamais de l'evenement, non
            // fiable) ; vide si market est injoignable ce cycle.
            Map<UUID, Map<UUID, Double>> parCategorie = proj.disponible()
                    ? parCategorie(global, proj.categorieParProduit())
                    : Map.of();
            Map<UUID, Set<String>> sujetsParCategorie =
                    sujetsParCategorie(parCategorie, agg.sujetsParProduit);

            List<Mono<Void>> ecritures = new ArrayList<>();
            ecritures.add(ecrireUn(CLE_GLOBAL, global));
            // Cap du nombre de dimensions ecrites par cycle : on garde celles
            // suivies par le plus de SUJETS DISTINCTS ; les autres retombent par TTL.
            dimensionsRetenues(parCategorie, sujetsParCategorie).forEach(e ->
                    ecritures.add(ecrireUn(PREFIXE_CAT + e.getKey(), e.getValue())));
            dimensionsRetenues(parZone, agg.sujetsParZone).forEach(e ->
                    ecritures.add(ecrireUn(PREFIXE_ZONE + e.getKey(), e.getValue())));
            // Ecritures a concurrence bornee, pas toutes lancees d'un coup.
            return Flux.fromIterable(ecritures).flatMap(m -> m, CONCURRENCE_ECRITURE).then();
        });
    }

    /**
     * Les {@code maxProduitsCategorises} produits candidats du cycle, classes par
     * nombre de SUJETS DISTINCTS (score en departage).
     *
     * <p>Classer d'abord par sujets distincts (et non par score) choisit les
     * produits que le plus de monde a reellement touches : un UUID forge, pousse
     * par un seul compte, a un seul sujet distinct et tombe en bas, meme avec un
     * gros score. Le plafond borne la charge imposee a market a la validation.
     */
    private List<UUID> candidats(Agregat agg) {
        return agg.global.entrySet().stream()
                .sorted(Comparator
                        .<Map.Entry<UUID, Double>>comparingInt(e -> nbSujetsProduit(agg, e.getKey()))
                        .reversed()
                        .thenComparing(Map.Entry.comparingByValue(Comparator.reverseOrder())))
                .limit(maxProduitsCategorises)
                .map(Map.Entry::getKey)
                .toList();
    }

    private static int nbSujetsProduit(Agregat agg, UUID produit) {
        Set<String> sujets = agg.sujetsParProduit.get(produit);
        return sujets == null ? 0 : sujets.size();
    }

    /** Les candidats qui existent reellement chez market (ordre sans importance). */
    private static Set<UUID> retenir(List<UUID> candidats, Set<UUID> existants) {
        Set<UUID> valides = new HashSet<>();
        for (UUID c : candidats) {
            if (existants.contains(c)) {
                valides.add(c);
            }
        }
        return valides;
    }

    /** Un classement reduit aux produits valides. */
    private static Map<UUID, Double> filtrer(Map<UUID, Double> scores, Set<UUID> valides) {
        Map<UUID, Double> resultat = new HashMap<>();
        scores.forEach((produit, score) -> {
            if (valides.contains(produit)) {
                resultat.put(produit, score);
            }
        });
        return resultat;
    }

    /** Chaque classement de zone reduit aux produits valides ; une zone vidée disparait. */
    private static Map<String, Map<UUID, Double>> filtrerZones(
            Map<String, Map<UUID, Double>> parZone, Set<UUID> valides) {
        Map<String, Map<UUID, Double>> resultat = new HashMap<>();
        parZone.forEach((zone, scores) -> {
            Map<UUID, Double> filtre = filtrer(scores, valides);
            if (!filtre.isEmpty()) {
                resultat.put(zone, filtre);
            }
        });
        return resultat;
    }

    /**
     * Les classements par categorie, la categorie etant celle que market attribue
     * au produit. Un produit sans categorie connue (market ne l'a pas rendue)
     * n'est simplement pas classe par categorie — il reste dans le global.
     */
    private static Map<UUID, Map<UUID, Double>> parCategorie(
            Map<UUID, Double> global, Map<UUID, UUID> categorieParProduit) {
        Map<UUID, Map<UUID, Double>> resultat = new HashMap<>();
        global.forEach((produit, score) -> {
            UUID categorie = categorieParProduit.get(produit);
            if (categorie != null) {
                resultat.computeIfAbsent(categorie, k -> new HashMap<>()).put(produit, score);
            }
        });
        return resultat;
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
        /** Plafond de produits distincts par identite attribuable, sur la fenetre. */
        private final int maxProduitsParSujet;

        Agregat(int maxProduitsParSujet) {
            this.maxProduitsParSujet = maxProduitsParSujet;
        }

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

        /** Sentinel commun des evenements anonymes SANS session : dedup en bloc. */
        private static final String ANON = "anon:";

        /**
         * Dedup par identite, sur la fenetre : une meme identite ne compte qu'UNE
         * fois par (produit, type). Sans cela, repeter le meme evenement — vue,
         * ajout panier, clic — gonflerait le score a volonte, et comme le score
         * pilote le classement, un seul acteur pourrait dominer la popularite.
         * La granularite est le TYPE (une vue ET un ajout panier de la meme
         * identite comptent chacun une fois, avec leur poids respectif).
         */
        private final Set<String> contributionsVues = new HashSet<>();

        /**
         * Produits distincts deja contribues par chaque identite attribuable, pour
         * plafonner l'influence d'un seul compte : un sujet ne peut pousser qu'un
         * nombre borne de produits distincts par fenetre (contre le gonflage de
         * sujets-distincts et la dilution du set de candidats par UUID forges).
         */
        private final Map<String, Set<UUID>> produitsParIdentite = new HashMap<>();

        void ajouter(EvenementAnalytique e) {
            UUID produit = e.getProduitId();
            if (produit == null) {
                return; // sans produit, rien a classer (ex. SearchNoResults pur)
            }
            double p = poids(e.getType());
            if (p <= 0) {
                return;
            }
            if (!contributionsVues.add(identiteDedup(e) + '|' + produit + '|' + e.getType())) {
                return; // doublon de la meme identite sur (produit, type) : deja compte
            }
            String sujet = identiteSujet(e);
            if (sujet != null && !sousLePlafond(sujet, produit)) {
                return; // cette identite a atteint son plafond de produits distincts
            }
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
         * Identite de DEDUPLICATION : le pseudonyme du sujet s'il est connu, sinon
         * la session ({@code s:}), sinon un sentinel anonyme COMMUN ({@code anon:}).
         *
         * <p>L'anonyme sans session s'effondre ainsi en une seule contribution par
         * (produit, type) sur toute la fenetre : faute d'identite, on ne peut pas
         * distinguer un rejeu d'un nouveau visiteur, on compte donc au plus une
         * fois — un visiteur anonyme ne peut pas gonfler un score en repetant.
         */
        private static String identiteDedup(EvenementAnalytique e) {
            String id = identiteAttribuable(e);
            return id != null ? id : ANON;
        }

        /**
         * Identite de SUJET DISTINCT (pour classer les dimensions au cap), ou
         * {@code null} si l'evenement n'a aucune identite attribuable (anonyme sans
         * session). Un sujet nul ne compte comme AUCUN sujet distinct : l'anonyme
         * sans session, deja effondre a la dedup, ne peut donc pas davantage hisser
         * une zone ou une categorie dans le classement des dimensions.
         */
        private static String identiteSujet(EvenementAnalytique e) {
            return identiteAttribuable(e);
        }

        /** Pseudonyme ({@code u:}) ou session ({@code s:}) ; null si ni l'un ni l'autre. */
        private static String identiteAttribuable(EvenementAnalytique e) {
            String sujet = e.getSujetPseudonyme();
            if (sujet != null && !sujet.isBlank()) {
                return "u:" + sujet;
            }
            String session = e.getSessionId();
            if (session != null && !session.isBlank()) {
                return "s:" + session;
            }
            return null;
        }

        /**
         * L'identite {@code sujet} peut-elle encore contribuer ce {@code produit} ?
         *
         * <p>Vrai si le produit est DEJA compte pour elle (un autre type du meme
         * produit ne consomme pas le plafond), ou si son plafond de produits
         * distincts n'est pas atteint — et alors on enregistre le produit. Faux
         * sinon : au-dela du plafond, les nouveaux produits de cette identite sont
         * ignores. Borne ce qu'un seul compte peut injecter par fenetre.
         */
        private boolean sousLePlafond(String sujet, UUID produit) {
            Set<UUID> produits = produitsParIdentite.computeIfAbsent(sujet, k -> new HashSet<>());
            if (produits.contains(produit)) {
                return true;
            }
            if (produits.size() >= maxProduitsParSujet) {
                return false;
            }
            produits.add(produit);
            return true;
        }
    }
}
