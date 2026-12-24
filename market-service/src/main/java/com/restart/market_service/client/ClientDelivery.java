package com.restart.market_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.market_service.exception.MarketException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Ce que delivery-service sait d'un compte, pour market : tient-il une adhésion
 * partenaire logistique ?
 *
 * <h2>Le garde-fou bidirectionnel, vu de market</h2>
 *
 * La règle — un compte boutique ne devient pas partenaire logistique, et un
 * partenaire logistique n'ouvre pas de boutique — a pour autorité le serveur.
 * delivery détient l'adhésion partenaire ; market détient la boutique. À
 * l'ouverture d'une boutique, market demande ICI à delivery si le compte est déjà
 * partenaire. (Le sens inverse est gardé par delivery, qui interroge market via
 * {@code /internal/market/comptes/{id}/portee}.)
 *
 * <h2>Appel sortant vers {@code /internal}, FAIL-CLOSED</h2>
 *
 * {@code GET ${delivery-service.url}/internal/deliveries/partenaires/existe}, en-tête
 * {@code X-Internal-Secret}, disjoncteur dédié — jamais par la passerelle.
 *
 * <ul>
 *   <li><b>URL absente</b> : le garde-fou n'est pas câblé dans cet environnement —
 *       on rend {@code false} (ne bloque pas l'ouverture) et on l'a journalisé au
 *       démarrage.</li>
 *   <li><b>delivery configuré mais injoignable</b> : FAIL-CLOSED — 503. Le
 *       garde-fou EST câblé ; une panne ne doit pas le contourner en silence. Le
 *       vendeur réessaiera. Même discipline que {@link ClientMedia#statutVendeur}
 *       (on n'ouvre pas une boutique sans avoir pu vérifier).</li>
 * </ul>
 */
@Component
public class ClientDelivery {

    private static final Logger log = LoggerFactory.getLogger(ClientDelivery.class);

    static final String DISJONCTEUR = "delivery-service-partenaire";
    static final String CHEMIN = "/internal/deliveries/partenaires/existe";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientDelivery(WebClient.Builder constructeurWebClient,
                          IDisjoncteurSortant disjoncteur,
                          @Value("${delivery-service.url:}") String urlDuService,
                          @Value("${security.internal-secret:}") String secretInterne,
                          @Value("${delivery-service.timeout-seconds:3}") long delaiEnSecondes) {
        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);

        if (this.urlDuService.isBlank()) {
            log.warn("delivery-service.url n'est pas configure : le garde-fou "
                    + "« un partenaire logistique n'ouvre pas de boutique » sera inactif.");
        }
    }

    /**
     * Ce compte tient-il une adhesion partenaire logistique vivante (en attente ou
     * approuvee) ? Fail-closed : delivery configure mais injoignable leve 503,
     * jamais un {@code false} par defaut.
     */
    public Mono<Boolean> estPartenaireLogistique(String authUserId) {
        if (urlDuService.isBlank() || authUserId == null || authUserId.isBlank()) {
            return Mono.just(false);
        }

        Mono<PartenaireExistence> appel = webClient.get()
                .uri(urlDuService + CHEMIN + "?authUserId={id}", authUserId)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(PartenaireExistence.class);

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .map(existence -> existence.partenaire())
                .onErrorResume(erreur -> {
                    log.warn("delivery-service indisponible ({}) : ouverture de boutique refusee "
                            + "(fail-closed, le garde-fou partenaire ne peut etre verifie)",
                            erreur.getClass().getSimpleName());
                    return Mono.error(MarketException.dependanceIndisponible("delivery-service"));
                });
    }

    /** Miroir de {@code InternalPartenaireController.PartenaireExistence}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PartenaireExistence(boolean partenaire) {
    }
}
