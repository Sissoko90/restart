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
 * bundle JavaScript. Et l'énumération de {@code /api/v1/admin/**} est <b>déjà
 * neutralisée</b> : la chaîne exige un jeton ({@code authenticated()}), donc un
 * scanner reçoit <b>401 pour tout chemin admin</b>, réel ou inventé — il ne
 * distingue rien. Trouver un chemin n'est pas y entrer.
 *
 * <h2>On ne compte QUE le 404 sur un chemin NON ROUTÉ, et pourquoi pas le 401</h2>
 *
 * Le seul signal compté est un <b>404 sur un chemin non routé</b>
 * ({@code CheminCible.serviceCible == null}) : {@code /wp-login.php},
 * {@code /.env}, {@code /.git/config}… par un client <b>authentifié</b> (son
 * jeton passe l'authentification, mais aucune route ne correspond). Ce signal
 * est sûr :
 *
 * <ul>
 *   <li><b>Non forçable.</b> On exige la présence de
 *       {@link JwtWebFilter#VALIDATED_CLAIMS_ATTRIBUTE} — l'attribut qu'un jeton
 *       VALIDÉ laisse sur l'échange. Un navigateur n'attache jamais le jeton
 *       Bearer d'une victime à une requête cross-origin (l'API est sans cookie
 *       de session) : un attaquant ne peut donc pas lui faire émettre un 404
 *       authentifié. ATTENTION — cette garde est indispensable : des chemins
 *       {@code permitAll} non routés ({@code /v3/api-docs/x},
 *       {@code /actuator/health/x}) rendent un 404 <b>anonyme</b>, lui forçable ;
 *       la présence d'un en-tête {@code Authorization} ne prouve rien, seul le
 *       jeton validé compte.</li>
 *   <li><b>Sans faux positif.</b> Un client légitime authentifié n'appelle
 *       jamais un chemin non routé. Un 404 <b>métier</b> (produit supprimé, id
 *       inconnu) arrive sur une route CONNUE : exclu par la garde « non routé ».</li>
 * </ul>
 *
 * <p><b>Le 401 anonyme n'est volontairement PAS compté.</b> Ce serait le cas le
 * plus courant d'un gobuster (requête sans jeton → 401 avant routage), mais le
 * compter serait une arme : une page tierce peut forcer le navigateur d'une
 * victime à émettre des requêtes anonymes ({@code <img src=…>}) vers des chemins
 * inconnus, et ces requêtes forcées sont <b>indistinguables</b> d'un scan
 * anonyme — même absence de jeton, en-tête {@code Sec-Fetch-Site} contournable
 * ({@code same-site}), {@code Referer} supprimable. Bannir sur ce signal ferait
 * tomber des innocents partageant une IP (NAT). Entre « rater le scanner
 * anonyme » et « bannir une victime », on choisit de ne pas punir l'innocent :
 * l'énumération anonyme ne fuit rien (401 uniforme, chemins déjà publics via le
 * SPA) et son volume est pris par {@code RedisRateLimitWebFilter} (429 → liste
 * noire). Le 403 (geo-blocage forgeable) et le 429 (déjà compté) sont exclus de
 * même.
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
     * 404 seul. Le 401 est exclu même s'il est configuré — il est forçable
     * cross-origin, voir la javadoc.
     */
    static final Set<Integer> STATUTS_PAR_DEFAUT = Set.of(404);

    /**
     * Statut jamais compté, quelle que soit la configuration : un 401 anonyme est
     * forçable depuis une page tierce et ferait bannir une victime.
     */
    private static final int STATUT_JAMAIS_COMPTE = 401;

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
        // Le 401 n'est JAMAIS compté : forçable cross-origin (voir la javadoc).
        // Ce verrou tient même si la configuration liste 401 par erreur.
        if (statut == STATUT_JAMAIS_COMPTE || !statutsSurveilles.contains(statut)) {
            return Mono.empty();
        }
        // EXIGE une authentification RÉELLEMENT validée — l'attribut que
        // JwtWebFilter ne pose qu'après avoir vérifié le jeton. C'est CE qui rend
        // le 404 non forçable : un navigateur n'attache jamais le Bearer d'une
        // victime en cross-origin, donc un attaquant ne peut pas lui faire
        // émettre un 404 AUTHENTIFIÉ. Sans cette garde, un 404 ANONYME sur un
        // chemin permitAll non routé (/v3/api-docs/x, /actuator/health/x) serait
        // compté — et il est forçable. La présence d'un en-tête Authorization ne
        // suffit PAS : seul le jeton validé prouve l'authentification.
        if (exchange.getAttribute(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE) == null) {
            return Mono.empty();
        }
        // NE PAS exempter sur Sec-Fetch-Site : c'est un en-tête CLIENT, qu'un
        // scanner (gobuster, curl — pas un navigateur) pose à volonté. Une
        // exemption « cross-site » serait un interrupteur d'évasion : un scanner
        // authentifié ajouterait Sec-Fetch-Site: cross-site à chaque requête pour
        // n'être jamais compté. Et elle ne protégerait rien : la victime forcée
        // en cross-origin est déjà couverte par la garde ci-dessus (sa requête
        // forcée est ANONYME — le Bearer n'est jamais attaché cross-origin — donc
        // sans claims validés, donc non comptée). Tout second garde-fou doit se
        // fonder sur un état vérifié serveur (p. ex. par sujet JWT validé), pas
        // sur un en-tête forgeable.
        // Chemin NON ROUTÉ seulement : un 404 sur une route connue est métier
        // (ressource réellement absente), pas un sondage.
        String chemin = exchange.getRequest().getPath().value();
        if (CheminCible.serviceCible(chemin) != null) {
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
