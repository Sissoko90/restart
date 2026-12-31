package com.restart.analytics_service.web;

import com.restart.analytics_service.dto.response.ComptageParType;
import com.restart.analytics_service.dto.response.SyntheseResponse;
import com.restart.analytics_service.dto.response.SyntheseResponse.ProduitPopulaire;
import com.restart.analytics_service.repository.EvenementAnalytiqueRepository;
import com.restart.analytics_service.repository.FaitAchatRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Synthese admin : ce qu'analytics SEUL possede.
 *
 * <h2>Pas de federation — c'est volontaire</h2>
 *
 * Analytics ne relit pas les stats des autres services : leurs endpoints
 * {@code /admin} exigent la signature de la passerelle, qu'un appel de service a
 * service ne porte pas (il rendrait des sections vides). Le front lit ces stats
 * directement. Ici on sert les signaux qu'analytics est seul a connaitre : le
 * volume et la nature des evenements comportementaux (sous consentement), les
 * faits d'achat agreges, et le classement de popularite.
 *
 * <p>Tout est agrege EN BASE (counts, group by, sum) ou lu dans Redis (classement
 * deja pret) : aucune lecture large sur le chemin requete. Reserve ADMIN /
 * SUPER_ADMIN par {@code SecurityConfig} ({@code /analytics/admin/**}).
 */
@RestController
@RequestMapping("/analytics/admin")
@Tag(name = "Synthese admin", description = "Signaux propres a analytics (evenements, achats, popularite).")
public class AdminAnalyticsController {

    private static final String CLE_GLOBAL = "populaire:global";
    private static final int TOP_PRODUITS = 20;

    private final EvenementAnalytiqueRepository evenements;
    private final FaitAchatRepository faits;
    private final ReactiveStringRedisTemplate redis;

    public AdminAnalyticsController(EvenementAnalytiqueRepository evenements,
                                    FaitAchatRepository faits,
                                    ReactiveStringRedisTemplate redis) {
        this.evenements = evenements;
        this.faits = faits;
        this.redis = redis;
    }

    @GetMapping("/synthese")
    @Operation(summary = "Synthese des signaux analytics (evenements, achats, popularite)")
    public Mono<SyntheseResponse> synthese(
            @RequestParam(value = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, jours);
        LocalDateTime depuis = LocalDateTime.now().minusDays(fenetre);

        Mono<Long> totalEvenements = evenements.countByOccurredAtGreaterThanEqual(depuis);
        Mono<List<ComptageParType>> parType = evenements.compterParTypeDepuis(depuis).collectList();
        Mono<Long> totalAchats = faits.countByOccurredAtGreaterThanEqual(depuis);
        Mono<Long> totalFrais = faits.sommeFraisDepuis(depuis);
        Mono<List<ProduitPopulaire>> top = topProduits();

        return Mono.zip(totalEvenements, parType, totalAchats, totalFrais, top)
                .map(t -> new SyntheseResponse(
                        fenetre,
                        t.getT1(),
                        t.getT2(),
                        t.getT3(),
                        t.getT4(),
                        t.getT5()));
    }

    /** Le top du classement global, deja pret dans Redis (id + score). */
    private Mono<List<ProduitPopulaire>> topProduits() {
        return redis.opsForZSet()
                .reverseRangeWithScores(CLE_GLOBAL, Range.closed(0L, (long) TOP_PRODUITS - 1))
                .collectList()
                .map(tuples -> {
                    List<ProduitPopulaire> liste = new ArrayList<>();
                    for (var t : tuples) {
                        UUID id = parse(t.getValue());
                        if (id != null && t.getScore() != null) {
                            liste.add(new ProduitPopulaire(id, t.getScore()));
                        }
                    }
                    return liste;
                });
    }

    private static UUID parse(String valeur) {
        try {
            return valeur == null ? null : UUID.fromString(valeur);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
