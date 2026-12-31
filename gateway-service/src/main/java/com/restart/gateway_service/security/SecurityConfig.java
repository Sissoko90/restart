package com.restart.gateway_service.security;

import com.restart.commons.security.JwksKeyProvider;
import com.restart.gateway_service.service.GeoLocationService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.server.authentication.HttpStatusServerEntryPoint;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.header.ReferrerPolicyServerHttpHeadersWriter;
import org.springframework.security.web.server.header.XFrameOptionsServerHttpHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.restart.commons.security.CheminsPublics;

/**
 * Chaîne de sécurité du Gateway.
 *
 * <h2>Pourquoi les filtres sont construits ici et non annotés {@code @Component}</h2>
 *
 * WebFlux collecte automatiquement <b>tous</b> les beans de type {@code WebFilter}
 * et les place dans la chaîne HTTP. Spring Security en est lui-même un. Un filtre
 * à la fois annoté {@code @Component} <b>et</b> ajouté par {@code addFilterAt}
 * s'exécutait donc <b>deux fois par requête</b> : une fois dans la chaîne externe,
 * une fois dans celle de Spring Security. C'était le cas des sept filtres du
 * Gateway, avec pour conséquences concrètes :
 * <ul>
 *   <li>un compteur de rate limiting incrémenté deux fois — le plafond réel
 *       valait la moitié de l'annoncé, 2 tentatives de connexion au lieu de 5 ;</li>
 *   <li>deux allers-retours Redis par requête pour chaque contrôle ;</li>
 *   <li>chaque événement de sécurité journalisé en double, ce qui fausse toute
 *       lecture des journaux et toute alerte fondée sur un décompte.</li>
 * </ul>
 *
 * Les filtres n'étant plus des beans {@code WebFilter}, leur seul point d'entrée
 * est cette classe, et leur ordre y est explicite.
 *
 * <p>Toute future implémentation de {@code WebFilter} destinée à cette chaîne doit
 * suivre la même règle. {@code FilterWiringTest} le vérifie.
 */
@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
public class SecurityConfig {

    @Value("${cors.allowed-origins:http://localhost:3000,http://localhost:4200}")
    private String allowedOrigins;

    /**
     * Détection du sondage de chemins (gobuster & co.). Actif par défaut : une
     * rafale de 404 sur des chemins NON ROUTÉS, par un client authentifié, depuis
     * une même IP nourrit l'enregistreur de violations, qui bannit au-delà du
     * seuil. Le 401 anonyme n'est volontairement pas compté (forçable
     * cross-origin). Désactivable — voir {@link SondageDeCheminsWebFilter}.
     */
    @Value("${gateway.scan-ban.actif:true}")
    private boolean scanBanActif;

    @Value("${gateway.scan-ban.statuts:404}")
    private String scanBanStatuts;

    // ------------------------------------------------------------------
    // Filtres : instanciés, jamais publiés comme beans WebFilter
    // ------------------------------------------------------------------

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http,
            JwksKeyProvider jwksKeyProvider,
            TokenRevocationChecker revocationChecker,
            ClientIpResolver clientIpResolver,
            GeoLocationService geoLocationService,
            @Qualifier("reactiveRedisTemplate") ReactiveRedisTemplate<String, String> gatewayRedis,
            @Qualifier("securityPublishedRedisTemplate") ReactiveRedisTemplate<String, String> securityPublishedRedis,
            @Value("${jwt.issuer:interface-service}") String jwtIssuer,
            @Value("${jwt.audience:}") String jwtAudience,
            io.micrometer.core.instrument.MeterRegistry meterRegistry,
            ParametresDeDebit parametresDeDebit,
            CachePolitiqueGateway cachePolitiqueGateway,
            ScopesMachineProperties scopesMachineProperties) {

        JwtWebFilter jwtWebFilter =
                new JwtWebFilter(jwksKeyProvider, revocationChecker, jwtIssuer, jwtAudience);

        // Un seul enregistreur, partage par tous les filtres qui detectent.
        // Compter les violations separement par filtre les rendrait invisibles
        // les unes aux autres : dix traversees et dix tentatives XSS depuis la
        // meme adresse doivent s'additionner.
        //
        // DB0 (securityPublishedRedis), PAS DB3 (sharedSecurity). La liste noire
        // d'IP a DEUX ecrivains : cet enregistreur (abus detecte par la
        // passerelle) ET security-service (regles posees depuis la console, qui
        // publie en DB0 comme la geo et la maintenance). Les faire ecrire dans
        // des bases differentes laissait IpBlacklistWebFilter ne lire qu'une
        // source : un blocage d'IP depuis la console, ecrit en DB0, n'etait
        // jamais lu (le filtre lisait DB3). On unifie les deux sources en DB0.
        SecurityViolationRecorder violationRecorder =
                new SecurityViolationRecorder(securityPublishedRedis, meterRegistry, cachePolitiqueGateway);

        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)  // API sans cookie de session : le jeton porte l'authentification
                // HTTP Basic et formLogin DESACTIVES, et un point d'entree qui
                // rend un 401 NU.
                //
                // Le ServerHttpSecurity fourni par Boot active Basic/formLogin par
                // defaut, et son point d'entree par defaut reste celui de Basic
                // meme apres desactivation : un 401 sur une surface protegee
                // (p. ex. `/` ou `/api/v1/users/me`) repondait
                // `WWW-Authenticate: Basic realm="Realm"`. Trompeur : l'API
                // s'authentifie par JWT (JwtWebFilter), aucun endpoint n'accepte
                // Basic ici, et le navigateur affichait pourtant une invite
                // d'identifiants qui ne menait a rien.
                //
                // On desactive les deux mecanismes ET on impose explicitement un
                // point d'entree HttpStatusServerEntryPoint(401) : le refus reste
                // un 401, mais sans en-tete de challenge. La documentation Swagger
                // garde SA propre authentification HTTP (DocumentationBasicAuthWebFilter,
                // filtre dedie qui s'execute AVANT cette chaine) : rien de ceci ne
                // la touche.
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .exceptionHandling(e -> e.authenticationEntryPoint(
                        new HttpStatusServerEntryPoint(HttpStatus.UNAUTHORIZED)))
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers("/api/v1/auth/**").permitAll()
                        // LES SONDES SONT LUES CHEZ LEUR SEUL DETENTEUR.
                        //
                        // Ce fichier portait la liste en dur : trois chemins
                        // EXACTS. Or `/actuator/health` exact ne reconnait pas
                        // `/actuator/health/liveness` — la sonde de groupe
                        // tombait donc sous la regle suivante,
                        // `hasRole("ADMIN")`, et rendait 401.
                        //
                        // MESURE SUR LA PLATEFORME EN MARCHE : Consul
                        // interrogeait /actuator/health/liveness, recevait 401,
                        // marquait le controle critique, et RETIRAIT
                        // interface-service du catalogue au bout de 30 s. Le
                        // service tournait, repondait en direct, et n'existait
                        // plus pour la passerelle — qui rendait 503 sur la
                        // connexion, interface-service etant l'autorite JWT.
                        //
                        // Le defaut etait masque parce que la clef
                        // `health-check-path` de ce service etait ecrite sous
                        // `gateway:` au lieu de `spring:`, donc inerte : Consul
                        // utilisait le defaut `/actuator/health`, qui passe. La
                        // correction de l'emplacement a rendu la regle visible.
                        //
                        // CheminsPublics porte deja les quatre motifs, dont
                        // `/actuator/health/**`. Sept modules sur neuf
                        // l'utilisent ; ce fichier et celui de l'autre module
                        // tenaient les deux seules listes divergentes, et c'est
                        // precisement ce que cette classe existe pour
                        // supprimer.
                        .pathMatchers(CheminsPublics.sondes().construire().motifsPermitAll()).permitAll()
                        .pathMatchers("/actuator/**").hasRole("ADMIN")

                        // Accusés de réception du fournisseur SMS, à destination
                        // d'auth-service. Public au Gateway par nécessité :
                        // AfrikSMS ne peut présenter aucun jeton, il ne connaît
                        // que l'URL déclarée. L'authentification est portée par
                        // le contrôleur en aval — un secret partagé dans la
                        // chaîne de requête, comparé à temps constant, et un 404
                        // sur refus.
                        .pathMatchers("/api/v1/sms/accuses/**").permitAll()

                        // Webhook Orange Money, à destination de payment-service.
                        // Public au Gateway par nécessité : Orange notifie depuis
                        // ses serveurs et ne présente ni JWT ni signature. Comme
                        // pour les accusés SMS, le Gateway signe l'appel en aval et
                        // l'authenticité métier repose sur le notif_token + la
                        // reconfirmation via l'API de statut (jamais sur le corps
                        // reçu). POST seul.
                        .pathMatchers(HttpMethod.POST, "/api/v1/payments/orange/notif").permitAll()

                        // Point d'entree jetons OAuth2 « machine a machine »
                        // (client_credentials), porte par auth-service. Public au
                        // Gateway par necessite : le client n'a pas encore de
                        // jeton, c'est ce qu'il vient chercher. permitAll ne veut
                        // pas dire ouvert : l'appel reste signe HMAC en aval, et
                        // auth-service verifie le couple identifiant/secret. POST seul.
                        .pathMatchers(HttpMethod.POST, "/api/v1/oauth2/token").permitAll()

                        // JWKS : public par nature — les services doivent pouvoir
                        // récupérer les clés publiques sans être déjà authentifiés.
                        .pathMatchers("/.well-known/jwks.json").permitAll()

                        // La documentation : `permitAll` ICI, mais gardee par
                        // DocumentationBasicAuthWebFilter, qui s'execute AVANT
                        // cette chaine (HIGHEST_PRECEDENCE + 8).
                        //
                        // `permitAll` ne veut donc pas dire « ouvert » : il veut
                        // dire « cette chaine n'est pas le juge ». Un navigateur
                        // qui charge Swagger ne porte aucun jeton JWT, donc
                        // exiger ici une authentification rendrait la
                        // documentation illisible ; c'est l'authentification
                        // HTTP dediee du filtre qui decide, et a celle-la le
                        // navigateur sait repondre.
                        .pathMatchers("/swagger-ui.html", "/swagger-ui/**").permitAll()
                        .pathMatchers("/v3/api-docs/**", "/api-docs/**").permitAll()
                        .pathMatchers("/webjars/**").permitAll()
                        // Les documents AGREGES des sept services. Sans cette
                        // ligne ils tomberaient sous anyExchange().authenticated()
                        // et l'interface Swagger resterait vide : la page se
                        // chargerait, et chaque document serait refuse en 401.
                        .pathMatchers("/api/v1/docs/**").permitAll()
                        // Bannière promotionnelle globale : lecture PUBLIQUE (GET),
                        // un visiteur non connecté doit la voir. L'écriture reste
                        // sous /api/v1/admin/settings (authentifiée, rôle admin).
                        .pathMatchers(HttpMethod.GET, "/api/v1/settings/banniere").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/settings/bannieres").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/settings/affiches").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/settings/theme-actif").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/settings/hero-images").permitAll()
                        // Evenements : la liste et le detail par slug sont publics
                        // (GET seul) ; l'ecriture reste sous /api/v1/admin/settings.
                        .pathMatchers(HttpMethod.GET, "/api/v1/settings/events").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/settings/events/**").permitAll()
                        // `/swagger-resources/**` a ete RETIRE : chemin springfox,
                        // la plateforme emploie springdoc 2.7. Rien ne le sert,
                        // donc l'ouvrir n'ajoutait qu'une exemption ayant l'air
                        // d'une decision.

                        // Connexion administrateur : protégée en aval par X-Admin-Secret
                        .pathMatchers("/api/v1/admin/login").permitAll()
                        .pathMatchers("/api/v1/admin/totp/qr-code").permitAll()

                        // La console de secours (« bris de glace », /maintenance/**)
                        // n'est plus routée par la passerelle : plus de permitAll ici.
                        // Elle est HORS-BANDE, joignable en loopback sur l'hôte
                        // d'interface-service. Voir GatewayRoutesConfig et
                        // scripts/recuperation-admin.sh.

                        // auth-service. La connexion d'un administrateur de la
                        // PLATEFORME est publique par necessite : il n'a aucun
                        // jeton a presenter avant de s'etre connecte. Declarees
                        // AVANT la regle generale, qui l'emporterait sinon.
                        // Surface SDK d'auth-service : ce qui precede
                        // l'obtention d'un jeton. Declare AVANT la regle
                        // generale, qui l'emporterait sinon.
                        //
                        // Miroir des permitAll de auth-service/SecurityConfig ;
                        // SurfacePubliqueSdkTest verifie que les deux listes ne
                        // divergent pas.
                        .pathMatchers(HttpMethod.POST,
                                "/api/v1/auth-sdk/login",
                                "/api/v1/auth-sdk/refresh",
                                "/api/v1/auth-sdk/forgot-password",
                                "/api/v1/auth-sdk/reset-password",
                                "/api/v1/auth-sdk/resend-code",
                                "/api/v1/auth-sdk/phone/auth-request",
                                "/api/v1/auth-sdk/phone/auth-verify",
                                "/api/v1/auth-sdk/phone/register-request",
                                "/api/v1/auth-sdk/phone/register-verify",
                                // Vérification du code à l'étape de saisie, sans
                                // consommation ni création de compte. Même
                                // surface publique que register-verify (pré-session).
                                "/api/v1/auth-sdk/phone/register-check",
                                "/api/v1/auth-sdk/email/auth-request",
                                "/api/v1/auth-sdk/email/auth-verify",
                                "/api/v1/auth-sdk/email/register",
                                "/api/v1/auth-sdk/email/register-verify",
                                "/api/v1/auth-sdk/email/register-check",
                                "/api/v1/auth-sdk/biometric/authenticate/initiate",
                                "/api/v1/auth-sdk/biometric/authenticate/verify",
                                "/api/v1/auth-sdk/security/not-me",
                                // « Je définis mon mot de passe » : fin du mode
                                // invitation (compte provisionné sans mot de passe).
                                // Le jeton à usage unique du corps est le secret ;
                                // aucun jeton d'accès requis. Miroir de JwtWebFilter
                                // et du permitAll d'auth-service.
                                "/api/v1/auth-sdk/definir-mot-de-passe",
                                "/api/v1/auth-sdk/oauth2/callback",
                                // Echange du code de remise contre les jetons.
                                // Les jetons ne voyagent plus dans l'URL de
                                // redirection ; le frontal les recupere ici, en
                                // POST. Public par necessite : l'appelant n'a
                                // pas encore de jeton, c'est ce qu'il vient
                                // chercher. Ce qui tient la porte est le code
                                // lui-meme — 32 octets aleatoires, usage unique,
                                // deux minutes.
                                "/api/v1/auth-sdk/oauth2/exchange",
                                "/api/v1/auth-sdk/admin/login",
                                "/api/v1/auth-sdk/admin/totp/enroll",
                                "/api/v1/auth-sdk/admin/totp/reset").permitAll()
                        .pathMatchers(HttpMethod.GET,
                                "/api/v1/auth-sdk/oauth2/authorize/**",
                                "/api/v1/auth-sdk/oauth2/callback/**",
                                // Voir JwtWebFilter : la liste des fournisseurs
                                // precede l'obtention d'un jeton.
                                "/api/v1/auth-sdk/oauth2/providers").permitAll()
                        .pathMatchers("/api/v1/auth-sdk/**").authenticated()
                        .pathMatchers("/api/v1/auth-admin/**").authenticated()
                        .pathMatchers("/api/v1/auth-users/**").authenticated()

                        // security-service : la politique de securite de toute
                        // la plateforme, reservee aux administrateurs.
                        //
                        // hasRole et non authenticated : ces endpoints refusent
                        // un pays entier, bloquent une adresse IP, coupent un
                        // service pour maintenance. Un client authentifie n'a
                        // aucune raison d'y toucher, et « authenticated » les
                        // lui ouvrirait — c'est la nuance qui separe une
                        // surface d'administration d'une surface de client.
                        .pathMatchers("/api/v1/security-admin/**").hasRole("ADMIN")

                        // Catalogue d'endpoints servi LOCALEMENT par la passerelle
                        // (lecture de la documentation OpenAPI d'un service, pour
                        // l'ecran de maintenance par endpoint). Meme garde que
                        // /security-admin, qui ouvre et ferme ces memes coupures :
                        // reserve a l'administration. Le handler reverifie le role
                        // (et accepte SUPER_ADMIN explicitement).
                        .pathMatchers("/api/v1/maintenance-catalogue").hasRole("ADMIN")
                        // Sante agregee des services : meme garde, meme raison.
                        .pathMatchers("/api/v1/services-sante").hasRole("ADMIN")

                        // ===================================================
                        // LE CATALOGUE, CONSULTABLE SANS COMPTE
                        // ===================================================
                        //
                        // Decision du 2026-11-16. Un visiteur doit pouvoir
                        // parcourir les articles avant d'avoir un compte : c'est
                        // ce que font Amazon et Cdiscount, et sans cela
                        // l'accueil, la recherche, les rayons et la fiche
                        // produit restent VIDES pour qui n'est pas connecte.
                        //
                        // CE QUI RESTE FERME, ET C'EST DECLARE D'ABORD
                        //
                        // `/market/boutiques/moi/**` est l'espace du vendeur :
                        // son dossier, ses pieces justificatives, son catalogue,
                        // ses stocks. `boutiques/**` le couvrirait, et les
                        // matchers sont evalues DANS L'ORDRE — place apres, la
                        // regle fermee ne serait jamais atteinte, et le dossier
                        // d'un commercant deviendrait public. C'est la seule
                        // facon de se tromper ici, et elle est silencieuse.
                        //
                        // LA VISIBILITE N'EST PAS LEVEE POUR AUTANT
                        //
                        // market-service decide seul ce qu'il montre, depuis
                        // PorteeDuCatalogue. Sans jeton, la portee est la plus
                        // etroite qui existe : les articles PUBLIQUE et APPROUVE
                        // du pays par defaut, des boutiques APPROUVEE. Un
                        // anonyme ne voit donc jamais plus que le moindre compte
                        // connecte — on ne gagne rien en se deconnectant.
                        //
                        // Et un jeton PRESENTE sur ces chemins reste valide :
                        // JwtWebFilter ne court-circuite pas, il etablit
                        // l'authentification puis laisse l'autorisation
                        // trancher. Un professionnel garde donc sa portee
                        // elargie sur les memes URL.
                        //
                        // GET SEULEMENT. Un POST sur un avis engage une
                        // personne, et personne ne peut s'engager anonymement.
                        .pathMatchers("/api/v1/market/boutiques/moi/**").authenticated()
                        .pathMatchers(HttpMethod.GET,
                                "/api/v1/market/produits",
                                "/api/v1/market/produits/**",
                                "/api/v1/market/categories",
                                "/api/v1/market/recherches/**",
                                "/api/v1/market/boutiques/**").permitAll()

                        // Les codes promo affiches a l'accueil : publics, en
                        // lecture seule. Miroir du permitAll d'order-service.
                        .pathMatchers(HttpMethod.GET, "/api/v1/orders/promotions/publiques").permitAll()

                        // API machine-a-machine du partenaire : AUCUN JWT utilisateur
                        // (le systeme du partenaire s'authentifie par cle + secret dans
                        // delivery). permitAll ICI ne veut pas dire ouvert : la requete
                        // reste signee HMAC par la passerelle, et delivery exige la cle.
                        // Meme logique que le webhook Orange / les accuses SMS.
                        .pathMatchers("/api/v1/partner/**").permitAll()

                        .pathMatchers("/api/v1/admin/geo/**").hasRole("ADMIN")
                        .pathMatchers("/api/v1/admin/**").authenticated()

                        .anyExchange().authenticated()
                )
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp
                                .policyDirectives("default-src 'self'; frame-ancestors 'none'; form-action 'self'"))
                        .frameOptions(frame -> frame.mode(XFrameOptionsServerHttpHeadersWriter.Mode.DENY))
                        .referrerPolicy(referrer -> referrer.policy(
                                ReferrerPolicyServerHttpHeadersWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        // HSTS : un an, sous-domaines inclus. Sans cet en-tête, la
                        // toute première requête d'un client reste interceptable.
                        .hsts(hsts -> hsts
                                .maxAge(Duration.ofDays(365))
                                .includeSubdomains(true))
                )
                // L'ordre suit le coût croissant du contrôle : ce qui se tranche
                // sans I/O passe avant ce qui interroge Redis, qui passe avant la
                // vérification cryptographique.
                // L'enregistreur de violations est partage par tous les filtres
                // qui detectent. Sans lui, IpBlacklistWebFilter lisait une cle
                // qu'aucun code n'ecrivait : la liste noire ne se remplissait
                // jamais, et dix traversees de repertoire depuis la meme adresse
                // n'avaient aucune consequence au-dela du refus de chaque
                // requete prise isolement.
                .addFilterBefore(new PathTraversalWebFilter(clientIpResolver)
                        .avecEnregistreur(violationRecorder), SecurityWebFiltersOrder.FIRST)
                // DB0 (securityPublishedRedis) : la meme base que l'enregistreur
                // de violations ci-dessus ET que security-service, qui y publie
                // les regles d'IP posees depuis la console. Lire DB3 ici rendait
                // ces regles inertes (ecrites en DB0, jamais lues).
                .addFilterAfter(new IpBlacklistWebFilter(securityPublishedRedis, clientIpResolver)
                        .avecCors(corsConfigurationSource()), SecurityWebFiltersOrder.FIRST)
                // Détection du sondage de chemins, APRÈS la liste noire : une IP
                // déjà bannie est refusée en amont et n'atteint pas ce filtre. Le
                // filtre observe le statut final (404 authentifié sur chemin NON
                // ROUTÉ ; le 401 anonyme, forçable cross-origin, n'est pas compté)
                // et signale la rafale à l'enregistreur ; il ne court-circuite
                // jamais. Recorder branché seulement si actif — sinon passe-plat.
                .addFilterAfter(construireSondageFilter(clientIpResolver, violationRecorder),
                        SecurityWebFiltersOrder.FIRST)
                .addFilterAfter(new GeoLocationWebFilter(geoLocationService, clientIpResolver), SecurityWebFiltersOrder.FIRST)
                // Maintenance : APRES la liste noire et la geolocalisation,
                // AVANT l'authentification.
                //
                // Apres les deux premiers, parce qu'une adresse bloquee n'a pas
                // a apprendre qu'un service est en travaux. Avant
                // l'authentification, parce qu'annoncer une coupure ne demande
                // pas de verifier un jeton : l'ordre inverse ferait repondre 401
                // a qui n'en a pas, ce qui est un message faux pendant une
                // maintenance.
                //
                // Ce filtre est la piece qui MANQUAIT : setting-service ecrivait
                // system.maintenance-mode et rien ne le lisait, donc une
                // maintenance activee ne coupait rien.
                // LE DEFAUT CORRIGE : ce filtre lisait `sharedSecurityRedis`
                // (DB3, l'espace de revocation JWT ecrit par interface-service),
                // alors que security-service PUBLIE les fenetres de maintenance
                // dans `security:maintenance` sur la base PROPRE au gateway (DB0,
                // `reactiveRedisTemplate`), exactement la ou GeoLocationService
                // lit `security:politique`. Resultat : le filtre lisait un hash
                // toujours vide, et AUCUNE maintenance — ni globale ni par
                // endpoint — ne coupait quoi que ce soit. On branche donc le
                // meme template que la politique (DB0).
                .addFilterAfter(new MaintenanceWebFilter(securityPublishedRedis)
                        .avecCors(corsConfigurationSource()), SecurityWebFiltersOrder.FIRST)
                // `avecCors` : ce filtre est pose a SecurityWebFiltersOrder.FIRST,
                // donc AVANT la chaine CORS. Quand il court-circuite, la reponse
                // part sans Access-Control-Allow-Origin, le navigateur la bloque,
                // et l'application voit une panne de reseau au lieu d'un 429.
                //
                // Mesure du 2026-11-16 : un 200 portait les en-tetes CORS, le 429
                // non — alors que Access-Control-Expose-Headers liste deja
                // Retry-After. Le message « reessayez dans 60 secondes » etait
                // ecrit et traduit, et ne pouvait jamais s'afficher.
                //
                // La MEME source de configuration est passee, pour qu'il n'existe
                // pas deux listes d'origines autorisees.
                .addFilterAfter(new RedisRateLimitWebFilter(gatewayRedis, clientIpResolver)
                        .avecEnregistreur(violationRecorder)
                        .avecCors(corsConfigurationSource())
                        .avecParametres(parametresDeDebit)
                        .avecCachePolitique(cachePolitiqueGateway), SecurityWebFiltersOrder.FIRST)
                .addFilterAfter(new XssProtectionWebFilter(clientIpResolver)
                        .avecEnregistreur(violationRecorder), SecurityWebFiltersOrder.FIRST)
                .addFilterAfter(new BodyXssScannerWebFilter(clientIpResolver)
                        .avecEnregistreur(violationRecorder), SecurityWebFiltersOrder.FIRST)
                // ApiVersionWebFilter n'est PLUS enregistré ici : il est devenu
                // un bean top-level (Ordered, HIGHEST_PRECEDENCE + 2) pour
                // s'exécuter AVANT GatewaySignatureFilter — il normalise la
                // version du chemin (/api/v{N} -> /api/v1) et doit l'avoir fait
                // quand la signature est calculée. Dans cette chaîne (+100), il
                // serait arrivé trop tard.
                .addFilterAt(jwtWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                // Application des scopes aux jetons MACHINE, juste APRES
                // l'authentification : JwtWebFilter a deja depose les claims
                // valides, ce filtre les lit et refuse un jeton machine hors de
                // ses scopes. Un jeton d'utilisateur ne porte pas token_use=machine
                // et traverse sans etre concerne — le trafic existant est intact.
                .addFilterAfter(new ScopeMachineWebFilter(scopesMachineProperties),
                        SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }

    /**
     * Construit le filtre de détection du sondage. L'enregistreur n'est branché
     * que si {@code gateway.scan-ban.actif} : sans enregistreur, le filtre est un
     * passe-plat qui ne compte rien, ce qui évite d'insérer conditionnellement
     * dans la chaîne fluente.
     */
    private SondageDeCheminsWebFilter construireSondageFilter(ClientIpResolver clientIpResolver,
                                                              SecurityViolationRecorder recorder) {
        SondageDeCheminsWebFilter filtre = new SondageDeCheminsWebFilter(clientIpResolver)
                .avecStatuts(statutsScanBan());
        return scanBanActif ? filtre.avecEnregistreur(recorder) : filtre;
    }

    /**
     * Les statuts surveillés, lus de {@code gateway.scan-ban.statuts}. Une valeur
     * illisible est ignorée plutôt que de faire échouer le démarrage : la liste
     * vide retombe sur le défaut du filtre (403/404).
     */
    private Set<Integer> statutsScanBan() {
        Set<Integer> statuts = new HashSet<>();
        for (String morceau : scanBanStatuts.split(",")) {
            String net = morceau.trim();
            if (net.isEmpty()) {
                continue;
            }
            try {
                statuts.add(Integer.parseInt(net));
            } catch (NumberFormatException illisible) {
                // Un statut non numérique dans la config ne doit pas empêcher le
                // Gateway de démarrer : on l'ignore, les autres restent.
            }
        }
        return statuts;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();

        // `*` avec `allowCredentials` est refusé par la spécification CORS et par
        // Spring. On échoue au démarrage plutôt qu'à la première requête.
        if (origins.contains("*")) {
            throw new IllegalStateException(
                    "cors.allowed-origins ne peut pas valoir '*' : les identifiants "
                            + "sont autorisés, ce qui exige une liste d'origines explicite.");
        }

        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        // Liste explicite : `X-Auth-User-Id` en est absent à dessein — c'est un
        // en-tête que seul le Gateway produit, l'autoriser en entrée inviterait
        // le navigateur à l'envoyer.
        configuration.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                "X-Requested-With",
                "X-CSRF-Token",
                // Identifiant STABLE d'appareil (une seule session par appareil).
                // Non secret : il ne sert qu'a dedupliquer les sessions d'un
                // compte deja authentifie. Sans cette ligne, le preambule CORS
                // refuse l'en-tete et le navigateur bloque toute requete qui le
                // porte.
                "X-Device-Id"
        ));
        configuration.setExposedHeaders(List.of(
                "Content-Type",
                "X-Rate-Limit-Limit",
                "X-Rate-Limit-Remaining",
                "Retry-After"
        ));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
