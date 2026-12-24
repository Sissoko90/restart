package com.restart.delivery_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.delivery_service.exception.DeliveryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.UUID;

/**
 * La fiche de COLLECTE d'une boutique, chez market-service (propriétaire de la
 * boutique).
 *
 * <h2>Appel sortant vers {@code /internal}, best-effort</h2>
 *
 * {@code GET ${market-service.url}/internal/market/boutiques/{id}}, en-tête
 * {@code X-Internal-Secret}, disjoncteur dédié — jamais par la passerelle
 * ({@code /internal/**} n'y est pas routé).
 *
 * <p>C'est délibérément best-effort : la livraison naît d'une commande DÉJÀ
 * PAYÉE. Si market est en panne, on ne perd pas la mission — on la crée sans les
 * coordonnées de collecte, et le dispatch les complétera. Une panne rend donc un
 * {@link Mono#empty()}, pas une erreur. Les coordonnées peuvent de toute façon
 * être nulles (le vendeur n'a pas encore posé son point) : l'appelant gère le nul.
 */
@Component
public class ClientMarket {

    private static final Logger log = LoggerFactory.getLogger(ClientMarket.class);

    static final String DISJONCTEUR = "market-service-boutique";
    static final String DISJONCTEUR_PORTEE = "market-service-portee";
    static final String CHEMIN = "/internal/market/boutiques/{id}";
    static final String CHEMIN_PORTEE = "/internal/market/comptes/{authUserId}/portee";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientMarket(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${market-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${market-service.timeout-seconds:3}") long delaiEnSecondes) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);
        disjoncteur.declarer(DISJONCTEUR_PORTEE);

        if (this.urlDuService.isBlank()) {
            log.warn("market-service.url n'est pas configuré : les coordonnées de collecte "
                    + "ne seront pas résolues (le dispatch les complétera), et le garde-fou "
                    + "« un compte boutique ne devient pas partenaire » sera inactif.");
        }
    }

    /**
     * Ce compte tient-il une boutique ? Garde-fou d'adhésion : un compte qui tient
     * une boutique ne peut pas ouvrir d'espace partenaire logistique (règle
     * bidirectionnelle, autorité serveur).
     *
     * <h3>Sémantique de panne</h3>
     *
     * <ul>
     *   <li><b>URL absente</b> : le garde-fou est inactif dans cet environnement —
     *       on rend {@code false} (ne bloque pas l'adhésion) et on l'a journalisé
     *       au démarrage. Le pair n'est pas câblé ici, on ne bride pas le flux.</li>
     *   <li><b>market configuré mais injoignable</b> : FAIL-CLOSED — on lève 503
     *       ({@link DeliveryException#dependanceIndisponible}). Le garde-fou EST
     *       câblé ; une panne ne doit pas le contourner en silence. Le demandeur
     *       réessaiera.</li>
     * </ul>
     *
     * @param authUserId le compte connecté qui dépose l'adhésion
     * @return {@code true} s'il tient une boutique (toute boutique, même en
     *         attente de modération : {@code boutiqueId} non nul)
     */
    public Mono<Boolean> possedeBoutique(String authUserId) {
        if (urlDuService.isBlank() || authUserId == null || authUserId.isBlank()) {
            return Mono.just(false);
        }

        Mono<PorteeCompte> appel = webClient.get()
                .uri(urlDuService + CHEMIN_PORTEE, authUserId)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(PorteeCompte.class);

        return disjoncteur.proteger(DISJONCTEUR_PORTEE, appel.timeout(delaiMaximal))
                .map(portee -> portee.boutiqueId() != null)
                .onErrorResume(erreur -> {
                    log.warn("market-service indisponible ({}) : adhésion partenaire refusée "
                            + "(fail-closed, le garde-fou boutique ne peut être vérifié)",
                            erreur.getClass().getSimpleName());
                    return Mono.error(DeliveryException.dependanceIndisponible("market-service"));
                });
    }

    /** La fiche de collecte, ou vide si market est injoignable / mal configuré. */
    public Mono<BoutiquePickup> pickup(UUID boutiqueId) {
        if (urlDuService.isBlank() || boutiqueId == null) {
            return Mono.empty();
        }

        Mono<BoutiquePickup> appel = webClient.get()
                .uri(urlDuService + CHEMIN, boutiqueId)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(BoutiquePickup.class);

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("market-service indisponible ({}) : livraison créée sans coordonnées "
                            + "de collecte", erreur.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    /**
     * Ce que market renvoie. {@code latitude}/{@code longitude} peuvent être nuls
     * tant que le vendeur n'a pas posé son point.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BoutiquePickup(String boutiqueId, String pays, String ville,
                                 String adresse, Double latitude, Double longitude) {
    }

    /**
     * La portée d'un compte chez market : {@code boutiqueId} non nul = le compte
     * tient une boutique (même en attente de modération). On ignore le reste.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PorteeCompte(UUID boutiqueId) {
    }
}
