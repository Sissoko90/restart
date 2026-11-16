package com.abdatytch.gateway_service.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**

 * Limitation de débit distribuée, partagée entre les instances du Gateway.
 *
 * <p>Trois plafonds selon la sensibilité du chemin : très bas sur les endpoints
 * d'authentification anonymes (c'est là que se tentent les attaques par force
 * brute), intermédiaire sur l'administration, normal ailleurs.
 *
 * <p><b>Deux corrections importantes par rapport à la version précédente.</b>
 * <ol>
 * <li>L'IP vient de {@link ClientIpResolver} et non plus directement de
 * {@code X-Forwarded-For}. Cet en-tête étant écrit par le client, il
 * suffisait d'en changer la valeur à chaque appel pour obtenir un compteur
 * neuf : la limite ne limitait rien.</li>
 * <li>Une panne Redis bascule sur {@link LocalRateLimiter} au lieu de laisser
 * tout passer. Un plafond par instance vaut mieux que pas de plafond.</li>
 * </ol>
 *
 * <h2>DEUX DEFAUTS MESURES LE 2026-11-16, SUR LE SERVICE EN MARCHE</h2>
 *
 * <h3>1. Le refus n'etait pas lisible par un navigateur</h3>
 *
 * Le 429 ne portait aucun en-tete CORS, la ou un 200 les porte tous — y
 * compris {@code Access-Control-Expose-Headers: … Retry-After}, ce qui montre
 * que quelqu'un voulait ce refus lisible.
 *
 * <p>Un navigateur bloque donc la reponse avant que le code la voie :
 * {@code fetch} leve un {@code TypeError}, et l'ecran affiche
 * « Connexion impossible. Verifiez votre reseau. » Le message
 * « trop de tentatives, reessayez dans 60 secondes » — ecrit, traduit, pret —
 * ne pouvait JAMAIS s'afficher.
 *
 * <p>Un plafond dont le refus se confond avec une panne de reseau n'apprend
 * rien a qui le recoit, et le fait reessayer tout de suite.
 *
 * <h3>2. Le plafond anonyme s'appliquait aux lectures authentifiees</h3>
 *
 * {@code PUBLIC_AUTH_LIMIT} vaut 5 par minute, et c'est juste : c'est la
 * valeur qui protege {@code /login}, {@code /register} et les OTP du bourrage.
 *
 * <p>Mais il frappait tout {@code /api/v1/auth-sdk/**}, dont
 * {@code GET /profile}, {@code GET /sessions},
 * {@code GET /alerts/new-login}, {@code GET /trusted-devices}. Mesure :
 * ouvrir l'espace personnel consomme deux appels, et l'onglet Securite cinq —
 * donc l'ecran de securite epuisait le plafond a lui seul et se brisait.
 *
 * <p>Et le compteur est PAR ADRESSE IP. Derriere un partage d'adresse — un
 * bureau, un cybercafe, le NAT d'un operateur mobile, ce qui est la norme au
 * Mali — cinq personnes qui consultent leur compte dans la meme minute
 * bloquaient la sixieme.
 *
 * <p>La regle retenue : <b>un GET sur un chemin d'authentification n'est pas
 * soumis au plafond anonyme.</b> Toutes les surfaces qui portent un secret —
 * mot de passe, code OTP, code TOTP — sont des POST, des PUT ou des DELETE, et
 * gardent les 5/min. Les deux seuls GET anonymes de cet espace
 * ({@code /oauth2/providers} et le rappel OAuth2) ne portent aucun secret :
 * les marteler n'apprend rien.
 */
public class RedisRateLimitWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimitWebFilter.class);

    private static final int PUBLIC_AUTH_LIMIT = 5;
    private static final int ADMIN_LIMIT = 50;
    private static final int PROTECTED_LIMIT = 100;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private static final String KEY_PREFIX = "rate_limit:";

    private final ReactiveRedisTemplate<String, String> redisTemplate;
    private final ClientIpResolver clientIpResolver;
    private final LocalRateLimiter fallbackLimiter;

    /**
     * Signale les depassements, pour que la liste noire se remplisse.
     *
     * <p>Peut etre {@code null} : le limiteur doit continuer a fonctionner meme
     * sans enregistreur, et les constructeurs existants sont conserves pour les
     * tests.
     */
    private SecurityViolationRecorder violationRecorder;

    /**
     * La configuration CORS de la chaine principale.
     *
     * <p>Peut etre {@code null} : le limiteur doit fonctionner sans elle, et
     * les constructeurs existants sont conserves pour les tests. Le refus est
     * alors simplement illisible par un navigateur — ce qui etait l'etat
     * precedent.
     */
    private CorsConfigurationSource corsSource;

    public RedisRateLimitWebFilter(ReactiveRedisTemplate<String, String> redisTemplate,
                                   ClientIpResolver clientIpResolver) {
        this(redisTemplate, clientIpResolver, new LocalRateLimiter(WINDOW));
    }

    RedisRateLimitWebFilter(ReactiveRedisTemplate<String, String> redisTemplate,
                            ClientIpResolver clientIpResolver,
                            LocalRateLimiter fallbackLimiter) {
        this.redisTemplate = redisTemplate;
        this.clientIpResolver = clientIpResolver;
        this.fallbackLimiter = fallbackLimiter;
    }

    /** Branche l'enregistreur de violations. */
    public RedisRateLimitWebFilter avecEnregistreur(SecurityViolationRecorder recorder) {
        this.violationRecorder = recorder;
        return this;
    }

    /** Branche la configuration CORS, pour que le 429 soit lisible. */
    public RedisRateLimitWebFilter avecCors(CorsConfigurationSource source) {
        this.corsSource = source;
        return this;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String clientIp = clientIpResolver.resolve(exchange);
        String path = exchange.getRequest().getPath().value();
        int limit = determineLimit(path, exchange.getRequest().getMethod());

        String redisKey = KEY_PREFIX + clientIp + ":" + normalizePath(path);

        return redisTemplate.opsForValue()
                .increment(redisKey)
                // Une reponse VIDE est traitee comme la panne qu'elle est.
                //
                // Sans cela, un Mono vide traversait tous les flatMap sans les
                // declencher : la requete n'etait ni transmise ni repondue, et
                // le client attendait jusqu'a son delai d'expiration.
                // onErrorResume ne s'appliquait pas — il n'y a pas d'erreur,
                // juste une absence de valeur. Le meme piege a ete trouve dans
                // IpBlacklistWebFilter.
                //
                // Le repli n'est PAS « laisser passer » : on bascule sur le
                // compteur local, en reutilisant le chemin degrade deja
                // correct. Laisser passer sans plafond exposerait l'essai de
                // mots de passe au moment precis ou la supervision est
                // degradee.
                .switchIfEmpty(Mono.error(new IllegalStateException(
                        "Redis n'a rien renvoye pour le compteur de debit")))
                // L'expiration est posee quand le compteur vaut 1, et REVERIFIEE
                // ensuite. La poser uniquement a 1 laissait une faille : si cet
                // appel echouait, la cle survivait SANS expiration, les appels
                // suivants n'y repassaient jamais, et le compteur ne redescendait
                // plus. Une adresse franchissait le plafond puis restait
                // definitivement limitee a cause d'un incident Redis d'une
                // seconde.
                .flatMap(count -> count == 1
                        ? redisTemplate.expire(redisKey, WINDOW).thenReturn(count)
                        : assurerExpiration(redisKey).thenReturn(count))
                .flatMap(count -> {
                    if (count > limit) {
                        log.warn("Plafond atteint pour {} sur {} ({}/{})",
                                clientIp, path, count, limit);
                        return signaler(clientIp, "rate-limit:" + normalizePath(path))
                                .then(tooManyRequests(exchange, limit));
                    }
                    exchange.getResponse().getHeaders().add("X-Rate-Limit-Limit", String.valueOf(limit));
                    exchange.getResponse().getHeaders()
                            .add("X-Rate-Limit-Remaining", String.valueOf(limit - count));
                    return chain.filter(exchange);
                })
                .onErrorResume(error -> {
                    log.error("Redis injoignable pour la limitation de débit, repli local : {}",
                            error.getMessage());
                    if (fallbackLimiter.tryConsume(clientIp + ":" + normalizePath(path), limit)) {
                        return chain.filter(exchange);
                    }
                    log.warn("Plafond local atteint pour {} sur {}", clientIp, path);
                    return tooManyRequests(exchange, limit);
                });
    }

    /** Repose l'expiration si elle manque, ce qui auto-repare une cle orpheline. */
    private Mono<Boolean> assurerExpiration(String cle) {
        return redisTemplate.getExpire(cle)
                .flatMap(duree -> duree == null || duree.isNegative() || duree.isZero()
                        ? redisTemplate.expire(cle, WINDOW)
                        : Mono.just(true))
                .defaultIfEmpty(true);
    }

    private Mono<Void> signaler(String clientIp, String motif) {
        return violationRecorder == null
                ? Mono.empty()
                : violationRecorder.enregistrer(clientIp, motif);
    }

    private Mono<Void> tooManyRequests(ServerWebExchange exchange, int limit) {
        exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        exchange.getResponse().getHeaders().add("X-Rate-Limit-Limit", String.valueOf(limit));
        exchange.getResponse().getHeaders().add("X-Rate-Limit-Remaining", "0");
        exchange.getResponse().getHeaders()
                .add("Retry-After", String.valueOf(WINDOW.getSeconds()));
        appliquerCors(exchange);
        return exchange.getResponse().setComplete();
    }

    /**
     * Pose les en-tetes CORS sur un refus, pour qu'un navigateur puisse le LIRE.
     *
     * <h3>Pourquoi ici, et pas en comptant sur la chaine</h3>
     *
     * Ce filtre court-circuite la requete : la chaine CORS de Spring Security
     * n'est jamais atteinte, et la reponse part sans
     * {@code Access-Control-Allow-Origin}. Le navigateur la bloque, et le code
     * de l'application voit une panne de reseau au lieu d'un 429.
     *
     * <p>Mesure : un 200 portait les en-tetes, le 429 non. Le message
     * « reessayez dans 60 secondes » etait ecrit et traduit, et ne pouvait pas
     * s'afficher.
     *
     * <h3>La liste des origines n'est PAS recopiee</h3>
     *
     * Elle vient du meme {@link CorsConfigurationSource} que la chaine
     * principale. Une seconde liste divergerait, et ce depot a deja paye cinq
     * fois cette erreur sur les chemins publics : l'une des deux finirait par
     * autoriser plus large que l'autre.
     *
     * <p>Une origine non autorisee ne recoit donc rien — ce qui est correct :
     * le refus reste un refus, simplement illisible pour qui n'avait pas le
     * droit d'appeler.
     */
    private void appliquerCors(ServerWebExchange exchange) {
        String origine = exchange.getRequest().getHeaders().getOrigin();
        if (origine == null || corsSource == null) {
            // Pas d'origine : appel serveur a serveur ou outil en ligne de
            // commande. Il n'y a rien a autoriser, et le refus est deja
            // lisible tel quel.
            return;
        }

        CorsConfiguration configuration = corsSource.getCorsConfiguration(exchange);
        if (configuration == null) {
            return;
        }

        String autorisee = configuration.checkOrigin(origine);
        if (autorisee == null) {
            return;
        }

        HttpHeaders entetes = exchange.getResponse().getHeaders();
        entetes.setAccessControlAllowOrigin(autorisee);
        if (Boolean.TRUE.equals(configuration.getAllowCredentials())) {
            entetes.setAccessControlAllowCredentials(true);
        }
        if (configuration.getExposedHeaders() != null
                && !configuration.getExposedHeaders().isEmpty()) {
            // SANS CECI, le navigateur livre la reponse mais CACHE
            // `Retry-After` : le code saurait qu'il est plafonne, sans savoir
            // pour combien de temps.
            entetes.setAccessControlExposeHeaders(configuration.getExposedHeaders());
        }
        // `Vary: Origin` : la reponse depend de l'origine demandee, et un cache
        // partage qui l'ignore servirait l'en-tete d'une origine a une autre.
        entetes.add(HttpHeaders.VARY, HttpHeaders.ORIGIN);
    }

    private int determineLimit(String path, HttpMethod methode) {
        // Tout l'espace d'authentification anonyme est traité comme sensible :
        // énumérer les chemins un par un laissait sans protection les endpoints
        // ajoutés ensuite — inscription, OTP, réinitialisation de mot de passe.
        //
        // /api/v1/auth-sdk/ A DU ETRE AJOUTE, et son absence etait une faille
        // ouverte :
        //
        //   "/api/v1/auth/"  ne prefixe PAS  "/api/v1/auth-sdk/..."
        //
        // La barre oblique finale ferme le motif sur le segment « auth ». Toute
        // la surface SDK d'auth-service — connexion, inscription, OTP,
        // reinitialisation — tombait donc dans PROTECTED_LIMIT, le plafond le
        // plus LAXE (100/min au lieu de 5/min). Et elle vient d'etre rendue
        // publique, donc atteignable sans jeton.
        //
        // Le defaut est de la meme famille que ceux deja corriges ici : un
        // controle de chemin qui designe moins large que son intention. Le
        // commentaire ci-dessus annoncait « tout l'espace d'authentification
        // anonyme », et il en manquait la moitie.
        if (path.startsWith("/api/v1/auth/") || path.startsWith("/api/v1/auth-sdk/")) {
            // UNE METHODE SANS EFFET N'EST PAS SOUMISE AU PLAFOND ANONYME.
            //
            // Les 5/min existent contre le bourrage de mots de passe et de
            // codes. Toutes ces surfaces sont des POST, PUT ou DELETE : un GET
            // de cet espace lit l'etat de SON PROPRE compte — profil,
            // sessions, appareils de confiance, reglage d'alerte — et exige
            // deja un jeton.
            //
            // Les laisser a 5/min cassait l'onglet Securite, qui en fait cinq
            // a lui seul. Et le compteur etant par ADRESSE IP, cinq personnes
            // derriere un meme NAT bloquaient la sixieme.
            //
            // OPTIONS EST DANS LA LISTE, ET SON ABSENCE ETAIT UNE REGRESSION
            // QUE J'AI MOI-MEME INTRODUITE. Une premiere version n'exemptait
            // que GET. Or tout appel authentifie depuis un navigateur est
            // PRECEDE d'un preambule CORS en OPTIONS : le budget se consommait
            // donc deux fois plus vite qu'avant, et le depassement nourrissait
            // la liste noire d'adresses.
            //
            //   Mesure : 8 preambules d'affilee -> 200 200 200 200 200 429 403 403
            //
            // Les trois derniers appels etaient refuses par la liste noire,
            // pour avoir demande l'autorisation de faire une lecture.
            //
            // Un preambule ne porte ni corps ni identifiants : il ne peut pas
            // etre une tentative de force brute. Il reste plafonne, a 100/min.
            //
            // Les deux seuls GET anonymes ici — /oauth2/providers et le rappel
            // OAuth2 — ne portent aucun secret : les marteler n'apprend rien.
            return estSansEffet(methode) ? PROTECTED_LIMIT : PUBLIC_AUTH_LIMIT;
        }
        if (path.startsWith("/api/v1/admin/") || path.startsWith("/actuator/")) {
            return ADMIN_LIMIT;
        }
        return PROTECTED_LIMIT;
    }

    /**
     * Cette methode peut-elle porter un secret ?
     *
     * <p>GET, HEAD et OPTIONS n'ont pas de corps et ne modifient rien : aucune
     * d'elles ne peut presenter un mot de passe ou un code. Le plafond pense
     * contre la force brute ne les concerne donc pas.
     *
     * <p>Une methode inconnue — {@code null} inclus — est traitee comme
     * SENSIBLE. C'est le sens prudent : un verbe qu'on ne reconnait pas ne
     * doit pas gagner le plafond le plus laxe par defaut.
     */
    private static boolean estSansEffet(HttpMethod methode) {
        return HttpMethod.GET.equals(methode)
                || HttpMethod.HEAD.equals(methode)
                || HttpMethod.OPTIONS.equals(methode);
    }

    /** Regroupe les identifiants de ressource : {@code /api/v1/users/123}  {@code /api/v1/users/*}. */
    private String normalizePath(String path) {
        String[] segments = path.split("/");
        if (segments.length > 4) {
            return String.join("/", segments[0], segments[1], segments[2], segments[3], "*");
        }
        return path;
    }
}
