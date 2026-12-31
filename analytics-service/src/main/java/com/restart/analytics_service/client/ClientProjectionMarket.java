package com.restart.analytics_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * La PROJECTION {@code (produitId, categorieId)} chez market, pour le JOB de
 * popularite — valider l'existence des produits classes et deriver leur
 * categorie, hors chemin requete.
 *
 * <h2>Pourquoi un client SEPARE de {@link ClientCatalogueMarket}</h2>
 *
 * Deux raisons, qui tiennent au disjoncteur.
 *
 * <ol>
 *   <li><b>Ne pas partager le disjoncteur user-facing.</b> {@link ClientCatalogueMarket}
 *       revalide la visibilite a la LECTURE d'un rail (chemin requete d'un
 *       utilisateur). Le job, lui, martele market par lots a chaque cycle. S'ils
 *       partageaient le disjoncteur {@code market-service-visibilite}, une rafale
 *       du job ouvrirait le disjoncteur et ferait echouer la revalidation d'un
 *       vrai utilisateur. Ce client porte donc son propre disjoncteur
 *       {@code market-service-projection}.</li>
 *   <li><b>Valider l'existence contre les identifiants forges.</b> Un client peut
 *       emettre des evenements portant des UUID produits inexistants pour pousser
 *       un faux produit dans un classement. Cette projection ne rend QUE les
 *       produits qui existent reellement : le job filtre ses classements a cet
 *       ensemble.</li>
 * </ol>
 *
 * <h2>Repli : disponible / indisponible, jamais « ensemble vide » ambigu</h2>
 *
 * Si market est injoignable, on NE DOIT PAS conclure « aucun produit n'existe »
 * (ce qui viderait tous les classements et rendrait analytics critique). Le
 * resultat porte donc un drapeau {@code disponible} : a false, le job GARDE ses
 * candidats sans filtrer l'existence et renonce aux categories ce cycle — la
 * reco revalide de toute facon la visibilite a la lecture.
 */
@Component
public class ClientProjectionMarket {

    private static final Logger log = LoggerFactory.getLogger(ClientProjectionMarket.class);

    static final String DISJONCTEUR = "market-service-projection";
    static final String CHEMIN_CATEGORIES = "/internal/market/produits/categories";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    /** Plafond du contrat market ({@code @Size(max=200)}) : on decoupe a cette taille. */
    private static final int TAILLE_LOT = 200;

    private static final ParameterizedTypeReference<List<ProduitCategorie>> TYPE_PROJECTION =
            new ParameterizedTypeReference<>() { };

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientProjectionMarket(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${market-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${market-service.timeout-seconds:5}") long delaiEnSecondes) {
        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
        disjoncteur.declarer(DISJONCTEUR);
    }

    /**
     * Projette les identifiants soumis, par lots de 200.
     *
     * @param produitIds les produits classes a valider/categoriser (toute taille)
     * @return un resultat portant un drapeau {@code disponible} ; a false (market
     *         injoignable, meme sur un seul lot), le job ne filtre pas l'existence
     */
    public Mono<ProjectionCategories> categoriesParIds(List<UUID> produitIds) {
        if (produitIds == null || produitIds.isEmpty()) {
            // Rien a projeter : disponible, resultat vide (le job n'a rien a filtrer).
            return Mono.just(ProjectionCategories.vide());
        }
        if (urlDuService.isBlank()) {
            log.warn("market-service.url absent : projection de categories indisponible "
                    + "— classements non filtres ce cycle.");
            return Mono.just(ProjectionCategories.indisponible());
        }
        return Flux.fromIterable(enLots(produitIds))
                .concatMap(this::projeterUnLot)
                .collectList()
                .map(lots -> {
                    Map<UUID, UUID> categories = new HashMap<>();
                    Set<UUID> existants = new HashSet<>();
                    for (ProduitCategorie pc : lots.stream().flatMap(List::stream).toList()) {
                        if (pc != null && pc.produitId() != null) {
                            existants.add(pc.produitId());
                            if (pc.categorieId() != null) {
                                categories.put(pc.produitId(), pc.categorieId());
                            }
                        }
                    }
                    return new ProjectionCategories(true, existants, categories);
                })
                .onErrorResume(e -> {
                    // Un seul lot en echec suffit a rendre la projection peu fiable :
                    // on ne filtre pas l'existence ce cycle plutot que de risquer de
                    // supprimer des produits reels (ceux des lots en echec).
                    log.warn("Projection market indisponible : {} — classements non filtres",
                            e.getClass().getSimpleName());
                    return Mono.just(ProjectionCategories.indisponible());
                });
    }

    private Mono<List<ProduitCategorie>> projeterUnLot(List<UUID> lot) {
        Mono<List<ProduitCategorie>> appel = webClient.post()
                .uri(urlDuService + CHEMIN_CATEGORIES)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(new DemandeProjection(lot))
                .retrieve()
                .bodyToMono(TYPE_PROJECTION)
                .defaultIfEmpty(List.of());
        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal));
    }

    private List<List<UUID>> enLots(List<UUID> source) {
        List<List<UUID>> lots = new ArrayList<>();
        for (int i = 0; i < source.size(); i += TAILLE_LOT) {
            lots.add(source.subList(i, Math.min(i + TAILLE_LOT, source.size())));
        }
        return lots;
    }

    // ================= CONTRAT SORTANT (declare ici, pas dans dto/) =================

    /** La demande : les candidats a projeter. */
    public record DemandeProjection(List<UUID> produitIds) {
    }

    /** Une ligne de projection : un produit existant et sa categorie (peut etre null). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProduitCategorie(UUID produitId, UUID categorieId) {
    }

    /**
     * Le resultat d'une projection.
     *
     * @param disponible          market a repondu (sinon : ne pas filtrer l'existence)
     * @param existants           les produits qui existent reellement
     * @param categorieParProduit la categorie des produits qui en ont une
     */
    public record ProjectionCategories(
            boolean disponible,
            Set<UUID> existants,
            Map<UUID, UUID> categorieParProduit) {

        static ProjectionCategories vide() {
            return new ProjectionCategories(true, Set.of(), Map.of());
        }

        static ProjectionCategories indisponible() {
            return new ProjectionCategories(false, Set.of(), Map.of());
        }
    }
}
