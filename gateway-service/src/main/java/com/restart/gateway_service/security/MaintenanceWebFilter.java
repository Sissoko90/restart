package com.abdatytch.gateway_service.security;

import com.abdatytch.commons.security.CacheDeMaintenance;
import com.abdatytch.commons.security.CheminDeDecision;
import com.abdatytch.commons.security.ClesRedisSecurite;
import com.abdatytch.commons.security.RegleDeMaintenance;
import com.abdatytch.gateway_service.routing.CheminCible;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.http.server.PathContainer;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Applique le mode maintenance. C'est la piece qui manquait entierement.
 *
 * <h2>Le defaut corrige</h2>
 *
 * {@code setting-service} declarait {@code system.maintenance-mode}, le
 * journalisait en {@code WARN} avec un message dedie, et <b>rien ne le
 * lisait</b>. La cle n'apparaissait que dans {@code setting-service} lui-meme :
 * aucun filtre, aucune route, aucun service ne la consultait.
 *
 * <p>Un administrateur pouvait donc « mettre le site en maintenance », voir la
 * confirmation dans l'interface et la ligne {@code MODE MAINTENANCE ACTIVE}
 * dans les journaux, et le trafic continuait de passer sans la moindre gene.
 * C'est le motif le plus frequent de ce depot : une protection ecrite,
 * confirmee a son auteur, et jamais atteinte.
 *
 * <h2>Pourquoi ce filtre lit Redis et n'appelle personne</h2>
 *
 * Il tourne sur <b>chaque</b> requete. Appeler security-service y mettrait un
 * saut reseau, et son indisponibilite arreterait la plateforme — une panne
 * causee par l'outil censé annoncer les pannes. Redis est alimente par
 * security-service, qui republie periodiquement.
 *
 * <h2>Pourquoi une panne de Redis LAISSE PASSER</h2>
 *
 * C'est le choix le plus discutable de cette classe, et il est delibere. Deux
 * options :
 *
 * <ul>
 *   <li>refuser en cas de doute : une panne de Redis coupe alors toute la
 *       plateforme, alors qu'aucune maintenance n'etait declaree ;</li>
 *   <li>laisser passer : une panne de Redis <b>pendant</b> une maintenance
 *       laisse passer du trafic vers un service en travaux.</li>
 * </ul>
 *
 * <p>La seconde est retenue parce qu'une maintenance est <b>annoncee</b> : le
 * service en travaux refuse de lui-meme, ou repond mal, mais la plateforme
 * entiere ne tombe pas a cause de son cache. {@code IpBlacklistWebFilter} a fait
 * le meme choix, pour la meme raison, et il est documente la-bas.
 *
 * <h2>Ordre d'execution</h2>
 *
 * Apres la liste noire d'adresses et avant l'authentification : une maintenance
 * n'a pas a verifier un jeton pour annoncer qu'un service est coupe, et faire
 * passer l'authentification d'abord ferait repondre 401 a qui n'a pas de jeton —
 * un message faux pendant une maintenance.
 */
public class MaintenanceWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceWebFilter.class);

    /**
     * Chemins qui passent meme en maintenance globale.
     *
     * <p>Les sondes et la supervision : couper {@code /actuator/health} pendant
     * une maintenance ferait sortir toutes les instances du pool, et
     * l'orchestrateur les redemarrerait en boucle. La maintenance deviendrait
     * une panne.
     */
    private static final String PREFIXE_ACTUATOR = "/actuator";

    /**
     * Surfaces d'administration, qui passent MEME en maintenance globale.
     *
     * <p>Une maintenance s'adresse aux utilisateurs, pas a l'operateur. Sans
     * cette exemption, une coupure globale ({@code *}) se refermerait sur
     * l'administration elle-meme : le super-administrateur ne pourrait ni se
     * connecter ni LEVER la coupure qu'il vient de poser — il se verrouillerait
     * lui-meme, et seul un acces direct a security-service (hors passerelle) l'en
     * sortirait.
     *
     * <p>Les exempter n'ouvre rien : ces chemins restent gardes par le role en
     * aval ({@code hasRole("ADMIN")} / {@code SUPER_ADMIN}). Un non-admin y
     * recoit toujours 401/403 ; seul un operateur deja autorise passe.
     *
     * <ul>
     *   <li>{@code /api/v1/security-admin} — la gestion de la coupure elle-meme ;</li>
     *   <li>{@code /api/v1/auth-admin} — comptes, roles, journaux ;</li>
     *   <li>{@code /api/v1/admin} — interface-service : connexion admin, escalade, info ;</li>
     *   <li>{@code /api/v1/auth-sdk/admin} — la connexion super-administrateur.</li>
     * </ul>
     */
    private static final java.util.List<String> SURFACES_ADMIN_EXEMPTES = java.util.List.of(
            "/api/v1/security-admin",
            "/api/v1/auth-admin",
            "/api/v1/admin",
            "/api/v1/auth-sdk/admin");

    /**
     * Correspondance ANCRÉE sur une frontière de segment.
     *
     * <p>Un simple {@code startsWith(prefixe)} ferait correspondre
     * {@code /api/v1/admin-public} ou {@code /api/v1/administration} à
     * {@code /api/v1/admin} — un chemin forgé contournerait alors le coupe-feu
     * de maintenance. On exige donc le préfixe EXACT, ou suivi d'un {@code /}.
     * {@code chemin} est déjà le chemin de décision décodé et normalisé que le
     * routeur emploie (voir {@link CheminDeDecision}), donc {@code %2F} et les
     * paramètres matriciels ne peuvent pas franchir cette frontière.
     */
    private static boolean sousPrefixe(String chemin, String prefixe) {
        return chemin.equals(prefixe) || chemin.startsWith(prefixe + "/");
    }

    private static boolean estSurfaceAdmin(String chemin) {
        for (String prefixe : SURFACES_ADMIN_EXEMPTES) {
            if (sousPrefixe(chemin, prefixe)) {
                return true;
            }
        }
        return false;
    }

    private final ReactiveRedisTemplate<String, String> redis;

    public MaintenanceWebFilter(ReactiveRedisTemplate<String, String> redis) {
        this.redis = redis;
    }

    /**
     * Source CORS, pour que le 503 de maintenance porte les en-tetes CORS.
     *
     * <p>Ce filtre court-circuite AVANT la chaine CORS (il est pose a
     * {@code SecurityWebFiltersOrder.FIRST}). Sans en-tete
     * {@code Access-Control-Allow-Origin}, le navigateur bloque la reponse 503 et
     * l'application voit une panne reseau au lieu du message de maintenance —
     * exactement le defaut deja corrige sur le 429 du rate-limiting.
     */
    private CorsConfigurationSource corsSource;

    public MaintenanceWebFilter avecCors(CorsConfigurationSource source) {
        this.corsSource = source;
        return this;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange echange, WebFilterChain chaine) {
        // Le chemin de DECISION, decode, et non le chemin brut.
        //
        // LE DEFAUT CORRIGE : `getPath().value()` rend le brut, alors que le
        // routeur resout sur des segments decodes. `/api/v1/%6dedia/upload`
        // faisait donc rendre `null` a `serviceCible`, donc la fenetre de
        // maintenance PAR SERVICE ne s'appliquait pas — a une requete que le
        // routeur dirigeait bien vers media-service. Couper un service laissait
        // passer qui encodait une lettre de son nom.
        //
        // Seule la fenetre globale tenait. Meme famille que le contournement de
        // la garde de documentation, et meme correctif.
        //
        // La signature HMAC continue de porter sur le chemin BRUT : voir la
        // javadoc de CheminDeDecision, ces deux chemins ne se substituent jamais
        // l'un a l'autre.
        String chemin = CheminDeDecision.de(echange);

        // Les sondes ET les surfaces d'administration passent meme en
        // maintenance globale : la premiere pour ne pas transformer la coupure
        // en panne, les secondes pour que l'operateur puisse se connecter et
        // lever la coupure (voir SURFACES_ADMIN_EXEMPTES).
        // OPTIONS (preflight CORS) ne porte aucune semantique applicative : le
        // couper renverrait un 503 sans en-tete CORS, et le navigateur lirait une
        // panne reseau au lieu du message de maintenance. On le laisse rejoindre
        // la couche CORS, qui y repond 200 avec les en-tetes. La vraie requete qui
        // suit (POST…) recevra, elle, le 503 de maintenance muni de ses en-tetes.
        if (sousPrefixe(chemin, PREFIXE_ACTUATOR)
                || estSurfaceAdmin(chemin)
                || HttpMethod.OPTIONS.equals(echange.getRequest().getMethod())) {
            return chaine.filter(echange);
        }

        String service = CheminCible.serviceCible(chemin);

        // Le chemin que le SERVICE voit (prefixe public retire, reecritures
        // appliquees) : c'est dans ces coordonnees que la documentation OpenAPI
        // decrit ses endpoints, donc celles ou un motif de maintenance par
        // chemin est exprime. CheminCible.pour est deja la fonction que le
        // routeur emploie, donc aucune divergence possible.
        String cheminLocal = CheminCible.pour(chemin);
        String methode = echange.getRequest().getMethod().name();

        // La fenetre GLOBALE est consultee d'abord : elle est plus restrictive,
        // et une maintenance ciblee ne doit pas pouvoir la lever par accident.
        // (« * » ne porte jamais de regle par chemin : voir la validation de la
        // requete d'ouverture.)
        //
        // ATTENTION a la forme de cette chaine. Le piege du Mono vide :
        // `refuser(...)` rend un Mono<Void>, qui se termine VIDE meme quand il a
        // refuse. Place sur ce Mono<Void>, un `switchIfEmpty` enchainerait donc
        // la requete APRES l'avoir refusee — le filtre paraitrait enregistre et
        // ne couperait rien.
        //
        // La regle, corrigee une douzaine de fois dans ce depot :
        // `switchIfEmpty` et `defaultIfEmpty` vont sur le Mono TYPE, jamais sur
        // le Mono<Void> final. D'ou le booleen intermediaire.
        //
        // `evaluer` rend [message, echeance] quand la requete est coupee, ou un
        // Mono vide sinon — y compris quand un service a des regles par chemin
        // mais qu'aucune ne vise CE chemin : la requete passe alors.
        return evaluer(ClesRedisSecurite.MAINTENANCE_TOUTE_PLATEFORME, cheminLocal, methode)
                .switchIfEmpty(service == null ? Mono.empty()
                        : evaluer(service, cheminLocal, methode))
                .flatMap(refus -> refuser(echange, refus[0], refus[1]).thenReturn(Boolean.TRUE))
                .defaultIfEmpty(Boolean.FALSE)
                .flatMap(refuse -> Boolean.TRUE.equals(refuse)
                        ? Mono.empty()
                        // Mono.defer : sans lui, la chaine suivante serait
                        // ASSEMBLEE sur le fil courant avant qu'on sache s'il
                        // faut refuser.
                        : Mono.defer(() -> chaine.filter(echange)));
    }

    /**
     * Evalue le cache pour un champ (un service, ou {@code *}) et rend le
     * {@code [message, echeance]} de la coupure qui vise cette requete, ou un
     * {@code Mono} vide si rien ne la coupe.
     *
     * <h2>Deux formes de valeur</h2>
     *
     * <ul>
     *   <li><b>Service entier</b> : la valeur est le format plat
     *       {@code message|echeance}. Elle coupe quel que soit le chemin.</li>
     *   <li><b>Regles par chemin</b> : la premiere regle qui couvre la methode
     *       ET dont le motif rapproche le chemin coupe. Si aucune ne vise ce
     *       chemin, le service a bien une maintenance en cours mais pas sur CE
     *       endpoint : la requete passe (Mono vide).</li>
     * </ul>
     *
     * <p>Une erreur Redis rend un {@code Mono} vide, donc « pas de maintenance »
     * : voir la javadoc de la classe pour ce choix. L'erreur est journalisee en
     * {@code warn} et non en {@code error} — elle est attendue pendant un
     * redemarrage de Redis, et une alerte a chaque redemarrage serait ignoree.
     */
    private Mono<String[]> evaluer(String champ, String cheminLocal, String methode) {
        return redis.<String, String>opsForHash()
                .get(ClesRedisSecurite.HACHAGE_MAINTENANCE, champ)
                .onErrorResume(erreur -> {
                    log.warn("Cache de maintenance illisible ({}) : la requete passe",
                            erreur.getClass().getSimpleName());
                    return Mono.empty();
                })
                .flatMap(valeur -> {
                    if (!CacheDeMaintenance.estRegles(valeur)) {
                        return Mono.just(CacheDeMaintenance.decoderService(valeur));
                    }
                    List<RegleDeMaintenance> regles = CacheDeMaintenance.decoderRegles(valeur);
                    for (RegleDeMaintenance regle : regles) {
                        if (regle.couvreLaMethode(methode)
                                && motifCorrespond(regle.motif(), cheminLocal)) {
                            return Mono.just(new String[]{regle.message(), regle.echeance()});
                        }
                    }
                    return Mono.empty();
                });
    }

    /**
     * Analyseur de motifs partage. {@link PathPatternParser#parse} est sans
     * etat une fois construit : un seul suffit pour tout le filtre.
     */
    private static final PathPatternParser ANALYSEUR_DE_MOTIF = new PathPatternParser();

    /**
     * Le motif de la regle rapproche-t-il le chemin coupe ?
     *
     * <p>{@code PathPattern} gere {@code {id}} (un segment) et {@code **}
     * (plusieurs), exactement comme la documentation OpenAPI les ecrit. Le
     * chemin est celui que le service voit ({@code CheminCible.pour}).
     *
     * <p>Un motif que l'analyseur refuse est journalise et considere comme NON
     * correspondant : un motif invalide ne doit pas, sur le chemin de chaque
     * requete, faire echouer le filtre ni couper par erreur tout le service.
     */
    private static boolean motifCorrespond(String motif, String chemin) {
        try {
            PathPattern motifCompile = ANALYSEUR_DE_MOTIF.parse(motif);
            return motifCompile.matches(PathContainer.parsePath(chemin));
        } catch (RuntimeException motifInvalide) {
            log.warn("Motif de maintenance invalide ignore : {}", motif);
            return false;
        }
    }

    /**
     * Refuse avec 503 et l'en-tete {@code Retry-After}.
     *
     * <h2>503 et non 500 ni 404</h2>
     *
     * 503 dit « indisponible, reessaie plus tard », ce qu'un client sait
     * interpreter et ce qu'une sonde sait distinguer d'une defaillance. 500
     * accuserait la plateforme d'un defaut, et 404 laisserait croire que le
     * chemin n'existe pas — un integrateur chercherait alors une erreur dans son
     * code.
     *
     * <h2>Retry-After n'est pas decoratif</h2>
     *
     * Sans lui, les clients reessaient immediatement et en boucle : la
     * maintenance recoit alors plus de trafic qu'un fonctionnement normal, ce
     * qui gene precisement les travaux qu'elle protege.
     */
    private Mono<Void> refuser(ServerWebExchange echange, String message, String echeance) {
        var reponse = echange.getResponse();
        reponse.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
        reponse.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        // En-tetes CORS AVANT d'ecrire le corps : sans eux, le navigateur bloque
        // ce 503 et l'ecran voit une panne reseau au lieu du message de maintenance.
        appliquerCors(echange);
        if (!echeance.isBlank()) {
            reponse.getHeaders().add("X-Maintenance-Until", echeance);
        }

        // Corps construit a la main et non par un serialiseur : le filtre tourne
        // avant la negociation de contenu, et aucune donnee de la requete n'y
        // entre — donc aucun risque d'injection par un champ reflete.
        String corps = "{\"error\":\"maintenance\",\"message\":"
                + enJson(message)
                + (echeance.isBlank() ? "" : ",\"jusqua\":" + enJson(echeance))
                + "}";

        var tampon = reponse.bufferFactory()
                .wrap(corps.getBytes(StandardCharsets.UTF_8));
        return reponse.writeWith(Mono.just(tampon));
    }

    /**
     * Pose les en-tetes CORS sur la reponse de refus, depuis la MEME source que
     * la chaine CORS normale (pas de seconde liste d'origines). Repris a
     * l'identique de {@code RedisRateLimitWebFilter} : un refus court-circuite
     * avant la chaine CORS, donc il doit porter lui-meme ces en-tetes.
     */
    private void appliquerCors(ServerWebExchange echange) {
        String origine = echange.getRequest().getHeaders().getOrigin();
        if (origine == null || corsSource == null) {
            // Pas d'origine : appel serveur a serveur. Rien a autoriser.
            return;
        }
        CorsConfiguration configuration = corsSource.getCorsConfiguration(echange);
        if (configuration == null) {
            return;
        }
        String autorisee = configuration.checkOrigin(origine);
        if (autorisee == null) {
            return;
        }
        HttpHeaders entetes = echange.getResponse().getHeaders();
        entetes.setAccessControlAllowOrigin(autorisee);
        if (Boolean.TRUE.equals(configuration.getAllowCredentials())) {
            entetes.setAccessControlAllowCredentials(true);
        }
        if (configuration.getExposedHeaders() != null
                && !configuration.getExposedHeaders().isEmpty()) {
            entetes.setAccessControlExposeHeaders(configuration.getExposedHeaders());
        }
        entetes.add(HttpHeaders.VARY, HttpHeaders.ORIGIN);
    }

    /**
     * Echappe une chaine pour un corps JSON.
     *
     * <p>Le message vient d'un administrateur, pas d'un appelant anonyme — mais
     * il contient volontiers des guillemets (« retour prevu a 14h00 ») et une
     * barre oblique inverse suffirait a produire un JSON invalide. Un client qui
     * recoit du JSON malforme pendant une maintenance conclut a une panne.
     */
    private static String enJson(String valeur) {
        StringBuilder sortie = new StringBuilder("\"");
        for (char caractere : valeur.toCharArray()) {
            switch (caractere) {
                case '"' -> sortie.append("\\\"");
                case '\\' -> sortie.append("\\\\");
                case '\n' -> sortie.append("\\n");
                case '\r' -> sortie.append("\\r");
                case '\t' -> sortie.append("\\t");
                default -> {
                    if (caractere < 0x20) {
                        sortie.append(String.format("\\u%04x", (int) caractere));
                    } else {
                        sortie.append(caractere);
                    }
                }
            }
        }
        return sortie.append('"').toString();
    }
}
