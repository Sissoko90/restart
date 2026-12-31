package com.restart.analytics_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.consent.ConsentementDeFinalite;
import com.restart.commons.resilience.IDisjoncteurSortant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Map;

/**
 * Le consentement par finalite, chez setting-service — avec cache Redis court et
 * repli FAIL-CLOSED.
 *
 * <h2>Pourquoi la surface /internal, et non l'endpoint public</h2>
 *
 * Il existe un endpoint public {@code /settings/users/{id}/consentements}, mais
 * il est GARDE PAR PROPRIETE ({@code ResourceOwnershipGuard}) et, surtout, il
 * passe par la passerelle : le {@code GatewayAccessWebFilter} de setting refuse
 * tout appel de ce chemin qui ne porte pas la signature HMAC de la passerelle.
 * Un appel de service a service ne la porte pas — il serait rejete, et le gate
 * tomberait fail-closed en PERMANENCE (tous les evenements ignores).
 *
 * <p>setting expose justement {@code GET /internal/settings/users/{id}} pour ce
 * cas : un service qui lit un consentement n'agit pour personne, ne porte aucun
 * jeton, et s'authentifie par le secret partage ({@code X-Internal-Secret}). On
 * y lit TOUTES les preferences brutes (cle -> valeur), puis on projette la
 * finalite {@code analytics} avec {@link ConsentementDeFinalite#lire} — la MEME
 * convention de cles que l'interface qui les ecrit et que setting qui les stocke.
 *
 * <h2>Fail-closed : l'absence de certitude vaut REFUS</h2>
 *
 * Analytics ne collecte un evenement comportemental QUE si la personne a accorde
 * la finalite {@code analytics}. Toute reponse autre qu'un {@code true} explicite
 * — {@code false}, {@code null} (non prononce), setting injoignable, disjoncteur
 * ouvert, erreur — vaut REFUS. On ne stocke alors rien, et le controleur rend
 * 202 sans ecrire. C'est la regle RGPD : le defaut ne doit jamais rouvrir un
 * traitement que la personne pensait avoir refuse.
 *
 * <h2>Pourquoi un cache court</h2>
 *
 * Le gate s'execute a CHAQUE evenement : sans cache, une rafale d'evenements
 * d'une meme session martelerait setting-service. Le cache (TTL court) absorbe la
 * rafale. On ne met en cache QUE la reponse accordee/refusee obtenue ; jamais un
 * echec (un echec ne doit pas se figer en « refus » durable, ni surtout en
 * « accorde »).
 */
@Component
public class ClientSettingConsentement {

    private static final Logger log = LoggerFactory.getLogger(ClientSettingConsentement.class);

    static final String DISJONCTEUR = "setting-service-consent";
    static final String PREFIXE_CACHE = "analytics:consent:analytics:";
    static final String CHEMIN_PREFS = "/internal/settings/users/{id}";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final ReactiveStringRedisTemplate redis;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;
    private final Duration ttlCache;

    public ClientSettingConsentement(
            @LoadBalanced WebClient.Builder constructeurEquilibre,
            IDisjoncteurSortant disjoncteur,
            ReactiveStringRedisTemplate redis,
            @Value("${setting-service.url:http://setting-service}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${setting-service.timeout-seconds:3}") long delaiEnSecondes,
            @Value("${analytics.consentement.cache-ttl-secondes:60}") long ttlSecondes) {
        this.webClient = constructeurEquilibre.build();
        this.disjoncteur = disjoncteur;
        this.redis = redis;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
        this.ttlCache = Duration.ofSeconds(Math.max(1, ttlSecondes));
        disjoncteur.declarer(DISJONCTEUR);
    }

    /**
     * La finalite {@code analytics} est-elle accordee pour ce compte ?
     *
     * @param authUserId le sujet (du JWT)
     * @return {@code true} seulement si accorde explicitement ; {@code false} dans
     *         TOUS les autres cas (fail-closed)
     */
    public Mono<Boolean> analytiqueAccorde(String authUserId) {
        if (authUserId == null || authUserId.isBlank()) {
            return Mono.just(false);
        }
        String cle = PREFIXE_CACHE + authUserId;
        return redis.opsForValue().get(cle)
                .map("true"::equals)
                .switchIfEmpty(interroger(authUserId)
                        .flatMap(accorde -> redis.opsForValue()
                                .set(cle, Boolean.toString(accorde), ttlCache)
                                // L'ecriture cache ne doit jamais faire echouer le gate.
                                .onErrorResume(e -> Mono.just(true))
                                .thenReturn(accorde)));
    }

    private Mono<Boolean> interroger(String authUserId) {
        if (urlDuService.isBlank()) {
            log.error("setting-service.url absent : gate consentement fail-closed (refus).");
            return Mono.just(false);
        }
        Mono<Boolean> appel = webClient.get()
                .uri(urlDuService + CHEMIN_PREFS, authUserId)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToFlux(PrefLue.class)
                // Collecte les preferences brutes en Map<cle, valeur>, puis projette
                // la finalite analytics par la convention partagee.
                .collectMap(PrefLue::key, PrefLue::value)
                .map((Map<String, String> prefs) ->
                        Boolean.TRUE.equals(ConsentementDeFinalite.lire(
                                prefs, ConsentementDeFinalite.Finalite.ANALYTICS)))
                .defaultIfEmpty(false);

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                // Fail-closed : toute panne (disjoncteur ouvert, delai, 4xx/5xx) = refus.
                .onErrorResume(e -> {
                    log.warn("Consentement indisponible pour un sujet : {} — fail-closed (refus)",
                            e.getClass().getSimpleName());
                    return Mono.just(false);
                });
    }

    /**
     * Une preference brute, telle que setting la rend. {@code @JsonIgnoreProperties}
     * : setting porte aussi {@code userId}/{@code updatedAt}, qui ne nous servent
     * pas ici — on ne lit que la cle et la valeur.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record PrefLue(String key, String value) {
    }
}
