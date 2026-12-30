package com.restart.gateway_service.security;

import com.restart.gateway_service.routing.CheminCible;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.Set;

/**
 * Détecte le SONDAGE de chemins — l'énumération au dictionnaire (gobuster,
 * dirb…) qui cherche des pages en essayant un mot après l'autre.
 *
 * <h2>Pourquoi ceci, et non renommer {@code /admin}</h2>
 *
 * Renommer {@code /admin} serait de la sécurité par l'obscurité, auto-défaite
 * ici : le frontend SanKadi publie tous les chemins d'administration dans son
 * bundle JavaScript. Et l'énumération de {@code /api/v1/admin/**} est <b>déjà
 * neutralisée</b> : la chaîne exige un jeton ({@code authenticated()}), donc un
 * scanner reçoit <b>401 pour tout chemin admin</b>, réel ou inventé — il ne
 * distingue rien. Trouver un chemin n'est pas y entrer.
 *
 * <h2>Ce que ce filtre attrape, sur les chemins NON ROUTÉS</h2>
 *
 * La valeur réside dans le scan des chemins non routés — {@code /wp-login.php},
 * {@code /.env}, {@code /.git/config}, {@code /phpmyadmin}… — dont les
 * dictionnaires sont remplis. Sur un tel chemin ({@code CheminCible.serviceCible
 * == null}), deux statuts trahissent un scan :
 *
 * <ul>
 *   <li><b>404</b> : un client <b>authentifié</b> qui vise un chemin inconnu
 *       (son jeton passe l'authentification, mais aucune route ne correspond).</li>
 *   <li><b>401 ANONYME</b> : un scanner <b>sans jeton</b>. Comme
 *       {@code anyExchange().authenticated()} s'applique avant le routage, une
 *       requête anonyme sur un chemin non routé reçoit 401, pas 404 — c'est le
 *       cas le plus courant d'un gobuster, et ne pas le compter viderait le
 *       filtre de son sens. On exige l'ABSENCE d'en-tête {@code Authorization}
 *       pour ce 401 : un jeton expiré d'un utilisateur légitime en porte un (et
 *       vise de toute façon des chemins routés), donc il n'est jamais compté.</li>
 * </ul>
 *
 * Ne sont PAS comptés : le 404/401 <b>métier</b> sur une route connue (produit
 * supprimé, session expirée sur {@code /users/me}…), le 403 (geo-blocage
 * forgeable) et le 429 (déjà compté par {@code RedisRateLimitWebFilter}).
 *
 * <h2>Le cross-site est entièrement écarté, et c'est assumé</h2>
 *
 * {@code Sec-Fetch-Site: cross-site} fait passer la requête sans la compter.
 * Sinon un attaquant ferait, depuis une page tierce, charger par le navigateur
 * d'une victime des URL inconnues ({@code <img src=…>}) et ferait bannir l'IP de
 * la <b>victime</b> — un déni de service retourné contre un innocent. Le prix de
 * cette protection : un scanner qui FORGE cet en-tête échappe à ce filtre
 * précis. C'est un tradeoff délibéré, et il est tenable — le contrôle échoue
 * vers le NON-bannissement d'innocents, le scan rapide reste arrêté par le
 * rate-limiter (429 → liste noire), et la surface admin reste gardée par
 * l'authentification. On ne construit pas de second compteur « cross-site » :
 * disproportionné pour un durcissement d'appoint.
 *
 * <h2>Le chemin d'erreur aussi</h2>
 *
 * Un 404 « aucune route » peut remonter en {@link ResponseStatusException}
 * plutôt qu'en statut posé sur une réponse terminée normalement. On observe donc
 * la complétion ({@code then}) ET l'erreur ({@code onErrorResume}, qui compte
 * puis réémet l'erreur inchangée).
 *
 * <h2>Place dans la chaîne</h2>
 *
 * Après {@link IpBlacklistWebFilter}. Ne court-circuite JAMAIS la requête. Non
 * {@code @Component} : construit dans {@code SecurityConfig}
 * ({@code FilterWiringTest} le vérifie).
 */
public class SondageDeCheminsWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(SondageDeCheminsWebFilter.class);

    /** Motif porté par la violation et l'étiquette de métrique. */
    static final String MOTIF = "sondage-de-chemins";

    /**
     * 404 (sondage authentifié) et 401 (scanner anonyme). Le 401 n'est compté
     * que SANS en-tête {@code Authorization} — voir {@link #apresStatut}.
     */
    static final Set<Integer> STATUTS_PAR_DEFAUT = Set.of(401, 404);

    private final ClientIpResolver clientIpResolver;
    private SecurityViolationRecorder violationRecorder;
    private Set<Integer> statutsSurveilles = STATUTS_PAR_DEFAUT;

    public SondageDeCheminsWebFilter(ClientIpResolver clientIpResolver) {
        this.clientIpResolver = clientIpResolver;
    }

    /** Branche l'enregistreur partagé. Sans lui, le filtre ne compte rien. */
    public SondageDeCheminsWebFilter avecEnregistreur(SecurityViolationRecorder recorder) {
        this.violationRecorder = recorder;
        return this;
    }

    /** Remplace la liste des statuts surveillés. Une liste vide ou nulle est ignorée. */
    public SondageDeCheminsWebFilter avecStatuts(Set<Integer> statuts) {
        if (statuts != null && !statuts.isEmpty()) {
            this.statutsSurveilles = Set.copyOf(statuts);
        }
        return this;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        // La chaîne N'EST PAS court-circuitée. On observe le statut final à la
        // complétion normale ET sur le chemin d'erreur (404 « aucune route »
        // remonté en ResponseStatusException), où l'on compte puis RÉÉMET.
        return chain.filter(exchange)
                .then(Mono.defer(() -> apresStatut(exchange, exchange.getResponse().getStatusCode())))
                .onErrorResume(erreur -> apresStatut(exchange, statutDe(erreur))
                        .then(Mono.error(erreur)));
    }

    private Mono<Void> apresStatut(ServerWebExchange exchange, HttpStatusCode code) {
        if (violationRecorder == null || code == null) {
            return Mono.empty();
        }
        int statut = code.value();
        if (!statutsSurveilles.contains(statut)) {
            return Mono.empty();
        }
        // Cross-site : entièrement écarté. Voir la javadoc — compter ferait
        // bannir la victime d'une page tierce ; le tradeoff est assumé.
        if ("cross-site".equalsIgnoreCase(
                exchange.getRequest().getHeaders().getFirst("Sec-Fetch-Site"))) {
            return Mono.empty();
        }
        // Chemin NON ROUTÉ seulement : un 404/401 sur une route connue est
        // métier (ressource absente, session expirée), pas un sondage.
        String chemin = exchange.getRequest().getPath().value();
        if (CheminCible.serviceCible(chemin) != null) {
            return Mono.empty();
        }
        // Un 401 ne compte que s'il est ANONYME : un jeton expiré/invalide d'un
        // utilisateur légitime porte un en-tête Authorization et ne doit pas
        // faire bannir. Un scanner anonyme n'en envoie pas.
        if (statut == 401
                && exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION) != null) {
            return Mono.empty();
        }
        String clientIp = clientIpResolver.resolve(exchange);
        log.debug("Réponse {} sur chemin non routé {} depuis {} — comptée comme sondage",
                statut, chemin, clientIp);
        // L'enregistreur exempte lui-même le loopback et avale ses erreurs Redis.
        return violationRecorder.enregistrer(clientIp, MOTIF);
    }

    /** Le statut porté par une erreur de la chaîne, ou {@code null} si aucun. */
    private static HttpStatusCode statutDe(Throwable erreur) {
        return erreur instanceof ResponseStatusException rse ? rse.getStatusCode() : null;
    }
}
