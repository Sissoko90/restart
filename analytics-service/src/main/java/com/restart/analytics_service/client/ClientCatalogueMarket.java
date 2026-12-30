package com.restart.analytics_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * La VISIBILITE d'un produit chez market-service, pour REVALIDER une
 * recommandation avant de la rendre.
 *
 * <h2>Market reste le seul juge de la visibilite</h2>
 *
 * Une reco n'affiche jamais un produit supprime, en attente de moderation, ou
 * d'une boutique suspendue. La regle vit chez market, et c'est lui qui conclut :
 * on lui soumet les candidats via {@code POST /internal/market/produits/visibles},
 * il resout la portee du demandeur (nommee ou anonyme) et ne rend que les
 * produits VISIBLES, deja enrichis (nom, prix, photo) comme une page de
 * catalogue. On recopierait sinon sa regle de visibilite — ce que le depot
 * interdit ({@code PorteeDuCatalogue}, detenteur unique).
 *
 * <h2>Pourquoi PAS {@code /internal/market/stock/decrire}</h2>
 *
 * {@code /decrire} est un contrat VARIANTE par variante (il exige un vrai
 * {@code varianteId} et une quantite, et un {@code authUserId} non nul). La
 * popularite, elle, est par PRODUIT, et un rail peut etre servi en anonyme. Lui
 * soumettre un produit comme une variante ne trouvait aucune declinaison et
 * rendait la reco toujours VIDE. La visibilite produit a donc sa surface propre.
 *
 * <h2>Repli : ne JAMAIS afficher plus que ce qui est confirme</h2>
 *
 * Si market est injoignable (disjoncteur ouvert, delai, URL absente), on ne rend
 * AUCUNE carte de ce lot plutot qu'une liste non verifiee. Mieux vaut une reco
 * plus courte qu'une reco qui pointe un produit disparu.
 */
@Component
public class ClientCatalogueMarket {

    private static final Logger log = LoggerFactory.getLogger(ClientCatalogueMarket.class);

    static final String DISJONCTEUR = "market-service-visibilite";
    static final String CHEMIN_VISIBLES = "/internal/market/produits/visibles";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private static final ParameterizedTypeReference<List<CarteProduit>> TYPE_CARTES =
            new ParameterizedTypeReference<>() { };

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientCatalogueMarket(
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

        if (this.urlDuService.isBlank()) {
            log.warn("market-service.url absent : la reco ne pourra pas revalider la "
                    + "visibilite et rendra des listes vides. Renseigner MARKET_SERVICE_URL.");
        }
    }

    /**
     * Les cartes des produits que market declare VISIBLES pour ce compte, parmi
     * les candidats soumis.
     *
     * @param authUserId l'acheteur (market resout sa portee), ou {@code null} pour
     *                   un visiteur anonyme (portee publique du pays par defaut)
     * @param produitIds les candidats issus du classement de popularite
     * @return les cartes visibles ; liste vide si market est injoignable (repli)
     */
    public Mono<List<CarteProduit>> cartesVisibles(String authUserId, List<UUID> produitIds) {
        if (produitIds == null || produitIds.isEmpty() || urlDuService.isBlank()) {
            return Mono.just(List.of());
        }
        DemandeVisibilite demande = new DemandeVisibilite(authUserId, produitIds);

        Mono<List<CarteProduit>> appel = webClient.post()
                .uri(urlDuService + CHEMIN_VISIBLES)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(demande)
                .retrieve()
                .bodyToMono(TYPE_CARTES)
                .defaultIfEmpty(List.of());

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorResume(e -> {
                    log.warn("Revalidation market indisponible : {} — reco sans ce lot",
                            e.getClass().getSimpleName());
                    return Mono.just(List.of());
                });
    }

    // ================= CONTRAT SORTANT (declare ici, pas dans dto/) =================

    /** La demande : un identifiant de compte (ou null) et des candidats. */
    public record DemandeVisibilite(String authUserId, List<UUID> produitIds) {
    }

    /**
     * La carte d'un produit visible, telle que market l'enrichit. Les champs non
     * utilises par le rail (description, variantes...) sont ignores.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CarteProduit(
            UUID id,
            UUID boutiqueId,
            String boutiqueNom,
            UUID categorieId,
            String nom,
            Long prix,
            String devise,
            BigDecimal noteMoyenne,
            Integer nombreAvis,
            List<String> photos) {

        /** La premiere photo signee, ou {@code null} si aucune. */
        public String image() {
            return photos == null || photos.isEmpty() ? null : photos.get(0);
        }
    }
}
