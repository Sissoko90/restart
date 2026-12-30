package com.restart.analytics_service.recommendation;

import com.restart.analytics_service.client.ClientCatalogueMarket;
import com.restart.analytics_service.client.ClientCatalogueMarket.CarteProduit;
import com.restart.analytics_service.dto.response.RecommandationResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sert une recommandation de POPULARITE (niveau 1), lue depuis les ZSET Redis
 * pre-calcules par {@code CalculPopulariteJob}, puis REVALIDEE aupres de market.
 *
 * <h2>Honnete par construction</h2>
 *
 * La reco ne remplace pas market : elle propose des candidats populaires, puis
 * ne garde que ceux que market declare VISIBLES pour ce compte — et rend la carte
 * que market a composee (nom, prix, photo), jamais un identifiant seul. On
 * sur-echantillonne le classement (on lit plus que le top-K demande) pour que le
 * filtrage laisse encore assez de produits.
 *
 * <h2>L'ordre de popularite est preserve</h2>
 *
 * market rend les cartes sans ordre significatif ; on les reordonne par le score
 * du classement, puis on coupe au top-K. Un candidat que market n'a pas rendu
 * (devenu invisible depuis le dernier calcul) disparait simplement.
 *
 * <h2>Cold start</h2>
 *
 * Un classement par categorie/zone vide retombe sur {@code populaire:global}. Si
 * meme le global est vide (base neuve), la liste est vide — jamais un produit
 * invente.
 */
@Slf4j
@Service
public class RecoService {

    private static final String CLE_GLOBAL = "populaire:global";
    private static final String PREFIXE_CAT = "populaire:cat:";
    private static final String PREFIXE_ZONE = "populaire:zone:";
    private static final String MODELE_VERSION = "popularite-v1";

    private final ReactiveStringRedisTemplate redis;
    private final ClientCatalogueMarket market;
    private final int topK;
    private final int surechantillon;
    private final Duration validite;

    public RecoService(ReactiveStringRedisTemplate redis,
                       ClientCatalogueMarket market,
                       @Value("${analytics.reco.top-k:12}") int topK,
                       @Value("${analytics.reco.surechantillon:4}") int surechantillon,
                       @Value("${analytics.reco.validite-minutes:10}") long validiteMinutes) {
        this.redis = redis;
        this.market = market;
        this.topK = Math.max(1, topK);
        this.surechantillon = Math.max(1, surechantillon);
        this.validite = Duration.ofMinutes(Math.max(1, validiteMinutes));
    }

    /** La page d'accueil : populaires globaux (incrément 1 : pas de personnalisation). */
    public Mono<RecommandationResponse> accueil(String authUserId, boolean personnaliser) {
        // personnaliser est accepte mais sans effet en incrément 1 (personnalisation
        // = incrément 2). On reste sur le classement global, honnete.
        return depuisClassement(CLE_GLOBAL, "Produits populaires en ce moment", authUserId);
    }

    /**
     * Populaires filtres par categorie et/ou zone, avec repli sur le global.
     * Precedence : zone, puis categorie, puis global.
     */
    public Mono<RecommandationResponse> populaires(String authUserId, String categorie, String zone) {
        String cle;
        String explication;
        if (zone != null && !zone.isBlank()) {
            // Meme normalisation qu'a l'ingestion (minuscules) pour que la cle lue
            // corresponde a la cle ecrite par le job.
            cle = PREFIXE_ZONE + zone.trim().toLowerCase(java.util.Locale.ROOT);
            explication = "Populaire dans votre zone";
        } else if (categorie != null && !categorie.isBlank()) {
            cle = PREFIXE_CAT + categorie;
            explication = "Populaire dans cette categorie";
        } else {
            cle = CLE_GLOBAL;
            explication = "Produits populaires en ce moment";
        }
        return depuisClassement(cle, explication, authUserId)
                .flatMap(reco -> reco.items().isEmpty() && !CLE_GLOBAL.equals(cle)
                        // Classement cible vide : cold start sur le global.
                        ? depuisClassement(CLE_GLOBAL, "Produits populaires en ce moment", authUserId)
                        : Mono.just(reco));
    }

    private Mono<RecommandationResponse> depuisClassement(String cle, String explication,
                                                          String authUserId) {
        int aLire = (long) topK * surechantillon > Integer.MAX_VALUE
                ? Integer.MAX_VALUE : topK * surechantillon;
        return redis.opsForZSet()
                .reverseRangeWithScores(cle, org.springframework.data.domain.Range.closed(0L, (long) aLire - 1))
                .collectList()
                .flatMap(tuples -> {
                    // Ordre du classement preserve ; parse defensif des membres.
                    Map<UUID, Double> scores = new LinkedHashMap<>();
                    for (var t : tuples) {
                        UUID id = parse(t.getValue());
                        if (id != null && t.getScore() != null) {
                            scores.putIfAbsent(id, t.getScore());
                        }
                    }
                    if (scores.isEmpty()) {
                        return Mono.just(reponse(List.of(), explication));
                    }
                    List<UUID> candidats = new ArrayList<>(scores.keySet());
                    return market.cartesVisibles(authUserId, candidats)
                            .map(cartes -> reponse(ordonner(cartes, scores), explication));
                });
    }

    /**
     * Reordonne les cartes rendues par market selon le score de popularite, puis
     * coupe au top-K. market ne garantit aucun ordre ; le classement, lui, est
     * l'ordre voulu.
     */
    private List<RecommandationResponse.Item> ordonner(List<CarteProduit> cartes,
                                                       Map<UUID, Double> scores) {
        Map<UUID, CarteProduit> parId = new LinkedHashMap<>();
        for (CarteProduit c : cartes) {
            if (c != null && c.id() != null) {
                parId.put(c.id(), c);
            }
        }
        List<RecommandationResponse.Item> items = new ArrayList<>();
        for (Map.Entry<UUID, Double> e : scores.entrySet()) {
            CarteProduit c = parId.get(e.getKey());
            if (c == null) {
                continue; // candidat non rendu par market : invisible, on l'ecarte
            }
            items.add(new RecommandationResponse.Item(
                    c.id(), e.getValue(), c.nom(), c.prix(), c.devise(),
                    c.boutiqueId(), c.boutiqueNom(), c.image(), c.noteMoyenne(), c.nombreAvis()));
            if (items.size() >= topK) {
                break;
            }
        }
        return items;
    }

    private RecommandationResponse reponse(List<RecommandationResponse.Item> items, String explication) {
        return new RecommandationResponse(
                items,
                explication,
                MODELE_VERSION,
                UUID.randomUUID().toString(),
                Instant.now().plus(validite));
    }

    private static UUID parse(String valeur) {
        try {
            return valeur == null ? null : UUID.fromString(valeur);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
