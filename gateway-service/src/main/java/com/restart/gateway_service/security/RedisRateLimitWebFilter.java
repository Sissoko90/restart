package com.restart.gateway_service.security;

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

    /**
     * Actions de gestion AUTHENTIFIÉES qui ne VÉRIFIENT aucun secret et n'ENVOIENT
     * aucun code. Un POST qui en relève ET porte un jeton {@code Bearer} obtient
     * le plafond protégé au lieu du plafond anonyme : l'appelant tient déjà un
     * jeton valide, et comme ces appels ne portent ni mot de passe ni code OTP/TOTP
     * à deviner, les marteler n'ouvre aucune attaque par force brute.
     *
     * <h3>Ce qui N'EST PAS ici, et pourquoi — la règle qui prime</h3>
     *
     * Toute écriture qui VÉRIFIE un secret reste au plafond anonyme (5/min), même
     * authentifiée : {@code password/change} (mot de passe courant),
     * {@code totp/confirm} et le retrait TOTP (code TOTP), {@code backup-codes}
     * (code), la DÉSACTIVATION d'un 2FA (mot de passe), et les {@code confirm-verify}
     * / {@code change-verify} (code). Les élever laisserait un jeton d'accès VOLÉ
     * brute-forcer le mot de passe ou un code — exactement ce que le plafond
     * protège (voir {@code RedisRateLimitWebFilterTest#ecritureNonExemptee}). Les
     * demandes d'envoi d'OTP ({@code confirm-request}, {@code auth-request})
     * restent aussi à 5/min, contre le spam de SMS/e-mail.
     *
     * <h3>Fail-closed</h3>
     *
     * Tout ce qui n'est pas dans cette liste — surface anonyme, écriture
     * vérifiant un secret, ou endpoint ajouté plus tard — reste à 5/min. Un oubli
     * est donc toujours SÛR, jamais exposé.
     */
    private static final java.util.Set<String> GESTION_AUTHENTIFIEE = java.util.Set.of(
            "/api/v1/auth-sdk/totp/enroll",
            "/api/v1/auth-sdk/2fa/sms/enable",
            "/api/v1/auth-sdk/2fa/email/enable",
            "/api/v1/auth-sdk/sessions",
            "/api/v1/auth-sdk/logout",
            "/api/v1/auth-sdk/alerts/");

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

    /**
     * Les plafonds, réglables et rechargeables à chaud. Peut être {@code null} :
     * les constructeurs des tests ne le posent pas, et on retombe alors sur les
     * constantes ci-dessus — comportement identique à l'origine.
     */
    private ParametresDeDebit parametres;

    /**
     * Débit dicté par la politique de sécurité publiée (cache rafraîchi en DB0).
     * Peut être {@code null} : les constructeurs des tests ne le posent pas, et
     * on retombe alors sur {@link #parametres} / les constantes. Quand il est
     * présent, il a la priorité sur le plafond « protégé » de la configuration
     * — c'est la console de sécurité qui pilote alors ce plafond.
     */
    private CachePolitiqueGateway cachePolitique;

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

    /** Branche les plafonds réglables/rechargeables (voir {@link ParametresDeDebit}). */
    public RedisRateLimitWebFilter avecParametres(ParametresDeDebit parametres) {
        this.parametres = parametres;
        return this;
    }

    /** Branche le débit piloté par la politique de sécurité (console d'admin). */
    public RedisRateLimitWebFilter avecCachePolitique(CachePolitiqueGateway cachePolitique) {
        this.cachePolitique = cachePolitique;
        return this;
    }

    private int limitePublique() {
        return parametres != null ? parametres.publicAuth() : PUBLIC_AUTH_LIMIT;
    }

    private int limiteAdmin() {
        return parametres != null ? parametres.admin() : ADMIN_LIMIT;
    }

    private int limiteProtegee() {
        int base = parametres != null ? parametres.protege() : PROTECTED_LIMIT;
        // La politique de securite, si elle definit un debit/min, pilote CE
        // plafond (trafic protege). Les plafonds plus stricts (anonyme 5/min,
        // admin) restent de la configuration : la politique ne porte qu'UNE
        // valeur, et l'imposer a la surface anonyme affaiblirait la protection
        // contre la force brute sur la connexion.
        return cachePolitique != null ? cachePolitique.debitParMinute(base) : base;
    }

    private Duration fenetre() {
        return parametres != null ? parametres.fenetre() : WINDOW;
    }

    /**
     * Vrai quand le PAIR de la socket est une adresse loopback.
     *
     * <p>C'est l'adresse réelle de la connexion TCP, pas un en-tête : rien que
     * l'appelant envoie ne peut la falsifier. Loopback uniquement — jamais le
     * privé (RFC 1918) ni le lien-local, où se trouvent les proxys/ingress.
     */
    private static boolean estPairLoopback(ServerWebExchange exchange) {
        java.net.InetSocketAddress pair = exchange.getRequest().getRemoteAddress();
        return pair != null && pair.getAddress() != null && pair.getAddress().isLoopbackAddress();
    }

    /**
     * L'exemption du trafic loopback est-elle activée ?
     * ({@code gateway.ratelimit.exempt-loopback})
     *
     * <p>Par défaut {@code false} : en production, où la bascule n'est pas posée,
     * le loopback reste plafonné — un reverse-proxy co-localisé ne peut donc pas
     * désactiver le plafond pour tout le monde. {@code parametres} absent (les
     * constructeurs de test ne le posent pas) vaut aussi {@code false} : fail-safe,
     * jamais d'exemption par omission.
     */
    private boolean exemptionLoopbackActivee() {
        return parametres != null && parametres.exemptLoopback();
    }

    /** Un jeton d'accès est présent : l'appel se réclame d'une session ouverte. */
    private static boolean porteJeton(ServerWebExchange exchange) {
        String entete = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return entete != null && entete.startsWith("Bearer ") && entete.length() > "Bearer ".length();
    }

    /** Le chemin relève-t-il d'une action de gestion authentifiée (allowlist) ? */
    private static boolean estGestionAuthentifiee(String path) {
        for (String prefixe : GESTION_AUTHENTIFIEE) {
            if (path.startsWith(prefixe)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String clientIp = clientIpResolver.resolve(exchange);

        // Le trafic dont le pair TCP est loopback n'est exempté du plafond QUE si
        // l'exemption est EXPLICITEMENT activée (gateway.ratelimit.exempt-loopback),
        // et par défaut elle ne l'est PAS.
        //
        // À quoi sert l'exemption. En développement, le navigateur et la
        // passerelle sont sur le même hôte (`::1`) : le tableau de bord admin y
        // tire au chargement une rafale d'appels (plusieurs /stats + files,
        // chacun précédé d'un préambule CORS en OPTIONS) qui dépassait le plafond
        // → 429 sur TOUT, préflight compris. On l'active donc EN DÉVELOPPEMENT.
        //
        // Pourquoi une bascule, DÉSACTIVÉE par défaut. L'ancienne version
        // exemptait tout pair loopback sans condition, sur l'hypothèse « en
        // production le pair n'est jamais loopback ». Cette hypothèse est FAUSSE
        // dans une topologie courante : un reverse-proxy (Nginx, Caddy)
        // co-localisé qui termine le TLS et relaie vers la passerelle en
        // `127.0.0.1` rend le pair loopback pour TOUT le trafic. L'exemption
        // inconditionnelle désactivait alors la limitation de débit pour tout le
        // monde — plus aucune protection contre la force brute de connexion en
        // production (mis en lumière par un pentest). Le défaut à `false` garantit
        // qu'en production — où on ne pose pas la bascule — le loopback reste
        // plafonné, quelle que soit la topologie.
        //
        // La bascule ne s'appuie sur AUCUN en-tête (que la pile HTTP peut
        // consommer en amont, rendant tout signal d'en-tête non fiable), seulement
        // sur la configuration : c'est l'opérateur qui décide, pas l'appelant.
        if (estPairLoopback(exchange) && exemptionLoopbackActivee()) {
            return chain.filter(exchange);
        }

        // Classer et compter sur le chemin CANONIQUE (percent-decode), jamais
        // sur la forme brute. Le routeur en aval matche des SEGMENTS DECODES
        // (PathPattern) : /api/v1/oauth%32/token est route vers /oauth2/token,
        // alors que startsWith("/api/v1/oauth2/") sur le brut est FAUX. Un
        // attaquant obtenait ainsi le plafond laxe sur une surface de bourrage
        // (login /api/v1/auth/, /oauth2/token, OTP). Decoder aligne la
        // classification sur le routage ET replie toutes les variantes
        // d'encodage sur UN SEUL compteur — sinon chaque encodage d'un meme
        // chemin ouvrait un quota neuf, autre contournement du plafond.
        String cheminBrut = exchange.getRequest().getPath().value();
        String path = cheminCanonique(cheminBrut);
        int limit = determineLimit(exchange, path);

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
                        ? redisTemplate.expire(redisKey, fenetre()).thenReturn(count)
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
                        ? redisTemplate.expire(cle, fenetre())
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
                .add("Retry-After", String.valueOf(fenetre().getSeconds()));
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

    private int determineLimit(ServerWebExchange exchange, String path) {
        HttpMethod methode = exchange.getRequest().getMethod();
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
        // /api/v1/oauth2/ (flot machine client_credentials) rejoint cet espace :
        // POST /oauth2/token s'authentifie par client_id + client_secret en
        // ANONYME. C'est exactement une cible de bourrage de secret — meme
        // famille que login. Sans cette ligne, le chemin tombait dans le plafond
        // laxe final (limiteProtegee). Il porte un secret en clair dans le corps,
        // jamais de Bearer, donc porteJeton() y est faux : il retombe sur
        // limitePublique() (5/min), le plafond strict voulu.
        if (path.startsWith("/api/v1/auth/")
                || path.startsWith("/api/v1/auth-sdk/")
                || path.startsWith("/api/v1/oauth2/")) {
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
            if (estSansEffet(methode)) {
                return limiteProtegee();
            }
            // POST/PUT/DELETE. Le plafond anonyme (5/min) vise le bourrage de
            // mots de passe et de codes sur les surfaces SANS jeton : login,
            // inscription, OTP, reset. Mais l'onglet Securite enchaine des
            // actions de gestion AUTHENTIFIEES (enroler le TOTP, activer un 2FA,
            // engendrer des codes, verifier un contact) qui, elles, portent un
            // jeton valide — les marteler n'aide a deviner aucun identifiant, et
            // les surfaces sensibles ont deja leur compteur d'essais par compte.
            //
            // On leur rend donc le plafond protege, mais SEULEMENT si le chemin
            // est dans l'allowlist ET qu'un Bearer est present. Fail-closed :
            // tout le reste — y compris une surface anonyme a qui on aurait
            // ajoute un faux Bearer, ou un endpoint futur — reste a 5/min.
            if (porteJeton(exchange) && estGestionAuthentifiee(path)) {
                return limiteProtegee();
            }
            return limitePublique();
        }
        if (path.startsWith("/api/v1/admin/") || path.startsWith("/actuator/")) {
            return limiteAdmin();
        }
        return limiteProtegee();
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
    /**
     * Chemin canonique pour la classification de plafond ET la cle de compteur :
     * on percent-decode (UTF-8) la forme brute, pour matcher la meme chose que
     * le routeur en aval (PathPattern, segments decodes).
     *
     * <p>{@code UriUtils.decode} ne transforme PAS {@code '+'} en espace — ce
     * n'est pas du form-urlencoded —, contrairement a {@code URLDecoder} : un
     * {@code '+'} dans un chemin reste un {@code '+'}. Une sequence {@code %}
     * malformee fait exception ; on garde alors le brut : un tel chemin ne
     * matche aucun endpoint reel (le routeur, qui decode aussi, le refusera),
     * donc rien a plafonner specialement.
     */
    private static String cheminCanonique(String brut) {
        try {
            return org.springframework.web.util.UriUtils.decode(
                    brut, java.nio.charset.StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            return brut;
        }
    }

    private String normalizePath(String path) {
        String[] segments = path.split("/");
        if (segments.length > 4) {
            return String.join("/", segments[0], segments[1], segments[2], segments[3], "*");
        }
        return path;
    }
}
