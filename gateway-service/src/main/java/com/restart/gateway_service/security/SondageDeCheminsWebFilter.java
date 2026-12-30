package com.restart.gateway_service.security;

import com.restart.gateway_service.routing.CheminCible;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * bundle JavaScript. Et surtout, l'énumération de {@code /api/v1/admin/**} est
 * <b>déjà neutralisée</b> : la chaîne de sécurité exige un jeton
 * ({@code authenticated()}), donc un scanner SANS jeton reçoit <b>401 pour tout
 * chemin admin</b>, réel ou inventé — il ne peut pas distinguer une vraie page
 * d'une fausse. Trouver un chemin n'est pas y entrer.
 *
 * <h2>Ce que ce filtre attrape réellement, et ce qu'il NE compte pas</h2>
 *
 * La valeur résiduelle est le scan des chemins <b>NON ROUTÉS</b> :
 * {@code /wp-login.php}, {@code /.env}, {@code /.git/config},
 * {@code /phpmyadmin}, {@code /admin} (sans {@code /api/v1})… — ce dont les
 * dictionnaires gobuster sont remplis. Ce filtre ne compte une réponse d'échec
 * que lorsque <b>TOUTES</b> ces conditions sont réunies ; chacune écarte un faux
 * positif ou un abus précis :
 *
 * <ul>
 *   <li><b>Statut 404</b> ({@code gateway.scan-ban.statuts}) : la signature d'un
 *       scan. On ne compte PAS le 401 (jeton expiré légitime derrière un NAT →
 *       rafale) ni le 429 (déjà compté par {@code RedisRateLimitWebFilter}) ni
 *       le 403 (un geo-blocage en produit, et il est forgeable cross-site).</li>
 *   <li><b>Chemin non routé</b> ({@code CheminCible.serviceCible == null}) : un
 *       404 renvoyé par un service sur une route connue est un 404 <b>métier</b>
 *       (produit supprimé, identifiant inconnu, catalogue public), PAS un
 *       sondage. C'est la garde qui évite de bannir une IP partagée sur du
 *       trafic normal.</li>
 *   <li><b>Jamais cross-site</b> ({@code Sec-Fetch-Site: cross-site}) : sinon un
 *       attaquant ferait, depuis une page tierce, charger par le navigateur
 *       d'une victime des URL inconnues et ferait bannir l'IP de la victime. Un
 *       scanner (gobuster, curl) n'envoie pas cet en-tête, donc reste détecté ;
 *       seule la fabrication cross-site via un navigateur est écartée.</li>
 * </ul>
 *
 * Réunies, ces conditions rendent le faux positif très improbable : un client
 * same-site sain n'appelle jamais un chemin non routé. Au-delà du seuil du
 * {@link SecurityViolationRecorder} (10 / 5 min), l'IP est bannie — même
 * mécanique que la traversée de répertoire et le XSS.
 *
 * <h2>Le chemin d'erreur aussi</h2>
 *
 * Un 404 « aucune route » peut remonter en {@link ResponseStatusException}
 * plutôt qu'en statut posé sur une réponse qui se termine normalement. On
 * observe donc les DEUX : la complétion ({@code then}) et l'erreur
 * ({@code onErrorResume}, qui réémet l'erreur après avoir compté). Sans cela, le
 * sondage visé — les chemins inconnus — échapperait précisément à la détection.
 *
 * <h2>Place dans la chaîne</h2>
 *
 * Après {@link IpBlacklistWebFilter} : une adresse déjà bloquée est refusée en
 * amont et n'atteint pas ce filtre. Ce filtre n'interrompt JAMAIS la requête. Il
 * n'est pas {@code @Component} : construit dans {@code SecurityConfig}
 * ({@code FilterWiringTest} le vérifie).
 */
public class SondageDeCheminsWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(SondageDeCheminsWebFilter.class);

    /** Motif porté par la violation et l'étiquette de métrique. */
    static final String MOTIF = "sondage-de-chemins";

    /** 404 seul : voir la javadoc pour l'exclusion du 401/403/429. */
    static final Set<Integer> STATUTS_PAR_DEFAUT = Set.of(404);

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
        // La chaîne N'EST PAS court-circuitée. On observe le statut final : à la
        // complétion normale (réponse proxifiée, statut posé) ET sur le chemin
        // d'erreur (404 « aucune route » remonté en ResponseStatusException), où
        // l'on compte puis RÉÉMET l'erreur inchangée.
        return chain.filter(exchange)
                .then(Mono.defer(() -> apresStatut(exchange, exchange.getResponse().getStatusCode())))
                .onErrorResume(erreur -> apresStatut(exchange, statutDe(erreur))
                        .then(Mono.error(erreur)));
    }

    private Mono<Void> apresStatut(ServerWebExchange exchange, HttpStatusCode code) {
        if (violationRecorder == null || code == null) {
            return Mono.empty();
        }
        if (!statutsSurveilles.contains(code.value())) {
            return Mono.empty();
        }
        // Cross-site : un attaquant pourrait, depuis une page tierce, faire
        // charger par le navigateur d'une victime des URL inconnues et faire
        // bannir l'IP de la victime. On ne compte donc jamais une requête
        // cross-site. Un scanner n'envoie pas cet en-tête : il reste détecté.
        if ("cross-site".equalsIgnoreCase(
                exchange.getRequest().getHeaders().getFirst("Sec-Fetch-Site"))) {
            return Mono.empty();
        }
        // Chemin NON ROUTÉ seulement : un 404 sur une route connue est un 404
        // métier (ressource réellement absente), pas un sondage. serviceCible
        // rend null quand aucun préfixe de service ne correspond.
        String chemin = exchange.getRequest().getPath().value();
        if (CheminCible.serviceCible(chemin) != null) {
            return Mono.empty();
        }
        String clientIp = clientIpResolver.resolve(exchange);
        log.debug("Réponse {} sur chemin non routé {} depuis {} — comptée comme sondage",
                code.value(), chemin, clientIp);
        // L'enregistreur exempte lui-même le loopback et avale ses erreurs Redis.
        return violationRecorder.enregistrer(clientIp, MOTIF);
    }

    /** Le statut porté par une erreur de la chaîne, ou {@code null} si aucun. */
    private static HttpStatusCode statutDe(Throwable erreur) {
        return erreur instanceof ResponseStatusException rse ? rse.getStatusCode() : null;
    }
}
