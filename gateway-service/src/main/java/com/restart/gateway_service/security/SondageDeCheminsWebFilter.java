package com.restart.gateway_service.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.Set;

/**
 * Détecte le SONDAGE de chemins — l'énumération au dictionnaire (gobuster,
 * dirb…) qui cherche les pages cachées en essayant un mot après l'autre.
 *
 * <h2>Pourquoi ceci, et non renommer {@code /admin}</h2>
 *
 * Renommer {@code /admin} en un mot secret serait de la sécurité par
 * l'obscurité, et elle est <b>auto-défaite</b> ici : le frontend SanKadi publie
 * tous les chemins d'administration dans son bundle JavaScript, lisible par
 * n'importe quel navigateur. Un attaquant n'a pas besoin de gobuster, il lit le
 * chemin dans l'onglet réseau. Et l'accès reste de toute façon gardé —
 * {@code /api/v1/admin/**} exige un jeton (voir {@code SecurityConfig}) : trouver
 * un chemin n'est pas y entrer.
 *
 * <p>La vraie défense contre l'énumération n'est pas de cacher le chemin, c'est
 * de <b>bannir l'IP qui sonde</b>. Un scan produit une rafale de réponses
 * d'échec ; ce filtre les compte et nourrit le {@link SecurityViolationRecorder}
 * déjà en place — même seuil, même liste noire, même fenêtre que la traversée de
 * répertoire ou le XSS. Au-delà du seuil, l'adresse est bloquée et le scan
 * s'arrête, quel que soit le nom des chemins.
 *
 * <h2>Quels statuts comptent, et lesquels NON</h2>
 *
 * <ul>
 *   <li><b>404</b> : la signature même d'un scan. Un SPA sain ne demande jamais
 *       un chemin d'API qui n'existe pas ; un gobuster n'obtient presque que ça
 *       sur ses mauvaises suppositions.</li>
 *   <li><b>403</b> : sondage d'autorisation. Un utilisateur légitime n'y tombe
 *       pas en rafale — l'interface masque ce qu'il ne peut pas faire, et un
 *       IDOR répond 404, pas 403.</li>
 *   <li><b>401 EXCLU par défaut</b> : un jeton expiré fait échouer en rafale les
 *       requêtes parallèles d'un utilisateur <b>légitime</b>, et plusieurs
 *       partagent une IP derrière un NAT d'opérateur. Compter le 401 bannirait
 *       ces gens-là. La force brute d'identifiants, elle, est arrêtée en amont
 *       par le verrouillage de compte d'auth-service et le secret admin.</li>
 *   <li><b>429 EXCLU</b> : déjà compté par {@code RedisRateLimitWebFilter}, qui
 *       le signale au même enregistreur. Le compter ici le doublerait.</li>
 * </ul>
 *
 * La liste est configurable ({@code gateway.scan-ban.statuts}) pour pouvoir
 * ajouter le 401 sur un déploiement sans NAT partagé, ou resserrer au seul 404.
 *
 * <h2>Place dans la chaîne</h2>
 *
 * Après {@link IpBlacklistWebFilter} : une adresse déjà bloquée est refusée en
 * amont et n'atteint pas ce filtre, donc son refus n'est pas recompté. Ce filtre
 * n'interrompt JAMAIS la requête — il observe le statut une fois la réponse
 * produite et se contente de signaler. Comme les autres, il n'est pas
 * {@code @Component} : il est construit dans {@code SecurityConfig}
 * ({@code FilterWiringTest} le vérifie).
 */
public class SondageDeCheminsWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(SondageDeCheminsWebFilter.class);

    /** Motif porté par la violation et l'étiquette de métrique. */
    static final String MOTIF = "sondage-de-chemins";

    /** 403 et 404 : voir la javadoc de la classe pour l'exclusion du 401/429. */
    static final Set<Integer> STATUTS_PAR_DEFAUT = Set.of(403, 404);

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
        // La chaîne N'EST PAS court-circuitée : on laisse la requête se traiter,
        // puis on observe le statut. Compter avant de répondre reviendrait à
        // deviner, et un 404 légitime (ressource réellement absente) ne se
        // distingue d'un sondage que par la RAFALE — ce que le recorder mesure.
        return chain.filter(exchange).then(Mono.defer(() -> apresReponse(exchange)));
    }

    private Mono<Void> apresReponse(ServerWebExchange exchange) {
        if (violationRecorder == null) {
            return Mono.empty();
        }
        HttpStatusCode code = exchange.getResponse().getStatusCode();
        if (code == null || !statutsSurveilles.contains(code.value())) {
            return Mono.empty();
        }
        String clientIp = clientIpResolver.resolve(exchange);
        log.debug("Réponse {} sur {} depuis {} — comptée comme sondage de chemins",
                code.value(), exchange.getRequest().getPath().value(), clientIp);
        // L'enregistreur exempte lui-même le loopback et avale ses erreurs Redis :
        // signaler ne doit jamais faire échouer une requête déjà répondue.
        return violationRecorder.enregistrer(clientIp, MOTIF);
    }
}
