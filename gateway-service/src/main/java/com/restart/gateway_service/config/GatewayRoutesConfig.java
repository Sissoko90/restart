package com.restart.gateway_service.config;

import com.restart.commons.security.HMACSignatureUtil;
import com.restart.commons.security.JwtClaimsReader;
import com.restart.gateway_service.routing.CheminCible;
import com.restart.gateway_service.security.ClientIpResolver;
import com.restart.gateway_service.security.JwtWebFilter;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.jsonwebtoken.Claims;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

import static org.springframework.web.reactive.function.server.RequestPredicates.*;
import static org.springframework.web.reactive.function.server.RouterFunctions.route;


/**


 * Configuration du routing réactif pour le Gateway
 * Architecture non-bloquante: Netty EventLoop (Selector) + Channels + Buffers + Worker Threads
 *
 * Flux:
 * 1. Client  Netty Selector (EventLoop) détecte la requête
 * 2. Channel alloue un Buffer pour lire les données
 * 3. Worker Thread traite la requête de manière asynchrone (Mono/Flux)
 * 4. WebClient proxifie vers auth-service via Consul (load balancing)
 * 5. Réponse retournée sans bloquer le thread
 */
@Configuration
@org.springframework.boot.context.properties.EnableConfigurationProperties({
        com.restart.gateway_service.routing.RoutesProduitProperties.class,
        com.restart.gateway_service.security.ScopesMachineProperties.class})
public class GatewayRoutesConfig {

    private static final Logger log = LoggerFactory.getLogger(GatewayRoutesConfig.class);

    /**

     * En-têtes dont le Gateway est le seul émetteur légitime : ils sont retirés
     * de la requête entrante avant proxification, puis réécrits à partir de
     * sources vérifiées (claims validés, IP résolue). Sans ce retrait, un client
     * pourrait annoncer lui-même son identité ou son adresse aux services aval.
     */
    private static final java.util.Set<String> GATEWAY_OWNED_HEADERS = java.util.Set.of(
            "x-auth-user-id",
            "x-user-role",
            "x-forwarded-for",
            "x-real-ip",
            // Pose par GatewaySignatureFilter a partir de l'IP resolue. Le
            // signature filter purge deja la version du client ; l'inscrire ici
            // aussi garantit qu'une valeur fournie par l'appelant ne passe pas,
            // meme si l'ordre des filtres changeait un jour.
            "x-client-ip",
            // Version d'API resolue par ApiVersionWebFilter. Gateway-owned : un
            // client ne doit pas pouvoir annoncer lui-meme la version vue par le
            // service. La valeur entrante est purgee ici, et reposee plus bas a
            // partir de l'attribut d'echange que le filtre a etabli.
            "x-api-version");

    /**
     * Les en-tetes de CONTEXTE NAVIGATEUR, qui ne traversent pas la passerelle.
     *
     * <h3>Le defaut mesure le 2026-11-16</h3>
     *
     * Une connexion depuis un navigateur rendait <b>403 avec un corps vide</b>,
     * la ou le meme appel en ligne de commande rendait 401 et le code
     * {@code AUTH_1001}. Experience controlee, trois appels espaces :
     *
     * <pre>
     *   sans Origin -> 401
     *   avec Origin -> 403
     *   sans Origin -> 401   (controle)
     * </pre>
     *
     * La cause : auth-service porte sa <b>propre</b> configuration CORS, et sa
     * liste d'origines autorisees — heritee de {@code application-dev.yml} —
     * valait {@code 3000, 8080, 4200}. La passerelle transmettait fidelement
     * l'{@code Origin} du navigateur, le filtre CORS du service y voyait une
     * origine inconnue, et refusait en 403 sans corps. La passerelle relayait
     * ce corps vide en {@code "{}"}, donc <b>sans code d'erreur</b> : le client
     * ne pouvait rien en dire de plus precis que « vous n'avez pas acces ».
     *
     * <h3>Pourquoi purger plutot qu'allonger les listes</h3>
     *
     * Un appel de la passerelle vers un service est un appel <b>de serveur a
     * serveur</b> : il n'a pas d'origine. Appliquer une politique d'origine de
     * navigateur a un tel appel est une erreur de categorie, et la rustine —
     * ajouter chaque nouvelle origine dans la configuration des onze services —
     * serait a refaire a chaque port de developpement et a chaque domaine.
     *
     * La passerelle est la seule porte, et c'est elle qui detient CORS : elle a
     * deja repondu au prevol et pose les en-tetes de reponse avant d'arriver
     * ici. Retirer ces en-tetes a la copie SORTANTE ne touche donc pas son
     * propre traitement CORS — les purger a l'entree le casserait.
     *
     * <h3>Distinct de {@link #GATEWAY_OWNED_HEADERS}</h3>
     *
     * Cette liste-la signifie « seule la passerelle a le droit de les
     * emettre » : ce sont des en-tetes d'identite qu'un client pourrait forger.
     * Celle-ci signifie « sans signification de serveur a serveur ». Deux
     * raisons differentes, deux listes.
     */
    private static final java.util.Set<String> EN_TETES_DE_CONTEXTE_NAVIGATEUR = java.util.Set.of(
            "origin",
            "access-control-request-method",
            "access-control-request-headers");

    /**
     * Delai maximal d'une proxification vers un service aval.
     *
     * <p>Plus long que les delais internes des services (5 s) : le Gateway
     * attend une reponse complete, qui inclut le travail du service aval. Une
     * connexion coute a elle seule 241 ms de BCrypt, et un televersement de
     * document bien davantage.
     *
     * <p>Mais borne tout de meme : sans delai, le disjoncteur pose juste
     * au-dessus ne voyait jamais echouer un service fige, donc ne s'ouvrait
     * jamais.
     */
    @Value("${gateway.proxy.timeout-seconds:30}")
    private long delaiDeProxificationEnSecondes;

    private java.time.Duration delaiDeProxification;

    @jakarta.annotation.PostConstruct
    void initialiserDelai() {
        this.delaiDeProxification =
                java.time.Duration.ofSeconds(delaiDeProxificationEnSecondes);
    }

    @Value("${gateway.secret.key}")
    private String gatewaySecretKey;

    private final ClientIpResolver clientIpResolver;

    /**
     * Le choix de l'instance aval, PARTAGE avec le relais WebSocket.
     *
     * <h3>Pourquoi il a quitte cette classe</h3>
     *
     * C'etait une methode privee d'ici. La passerelle a desormais deux chemins
     * qui proxifient : ce {@code RouterFunction} pour l'HTTP, et
     * {@code RelaisWebSocket} pour la montee en protocole, que
     * {@code WebClient} ne sait pas faire. Deux copies auraient donne deux
     * politiques d'equilibrage pour une seule passerelle.
     *
     * <p>{@link com.restart.gateway_service.routing.ChoixDInstance} porte le
     * raisonnement : l'equilibrage round-robin, le repli journalise quand aucun
     * equilibreur n'existe, et le defaut d'origine qu'il corrige — la
     * resolution par {@code getInstances(nom).next()}, qui envoyait tout le
     * trafic a une seule instance.
     */
    private final com.restart.gateway_service.routing.ChoixDInstance choixDInstance;
    private final CircuitBreaker authServiceCircuitBreaker;
    private final CircuitBreaker userServiceCircuitBreaker;
    private final CircuitBreaker defaultCircuitBreaker;

    /**
     * Le signataire HMAC, partage avec {@code GatewaySignatureFilter}.
     *
     * <p>Le catalogue d'endpoints lit la documentation OpenAPI d'un service via
     * son {@code /v3/api-docs}, que les services n'exemptent du jeton mais JAMAIS
     * de la signature. Une signature fraiche est donc forgee pour ce chemin,
     * exactement comme le filtre le fait pour une requete proxifiee.
     */
    private final HMACSignatureUtil hmacSignatureUtil;

    /** Lecteur JSON de la documentation OpenAPI recue. Sans etat, partageable. */
    private static final com.fasterxml.jackson.databind.ObjectMapper LECTEUR_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    public GatewayRoutesConfig(
            com.restart.gateway_service.routing.ChoixDInstance choixDInstance,
            ClientIpResolver clientIpResolver,
            HMACSignatureUtil hmacSignatureUtil,
            @Qualifier("authServiceCircuitBreaker") CircuitBreaker authServiceCircuitBreaker,
            @Qualifier("userServiceCircuitBreaker") CircuitBreaker userServiceCircuitBreaker,
            @Qualifier("defaultCircuitBreaker") CircuitBreaker defaultCircuitBreaker) {
        this.choixDInstance = choixDInstance;
        this.clientIpResolver = clientIpResolver;
        this.hmacSignatureUtil = hmacSignatureUtil;
        this.authServiceCircuitBreaker = authServiceCircuitBreaker;
        this.userServiceCircuitBreaker = userServiceCircuitBreaker;
        this.defaultCircuitBreaker = defaultCircuitBreaker;
    }

    /**

     * RouterFunction pour routing manuel réactif
     * Remplace Spring Cloud Gateway qui n'existe pas dans Spring Boot 4.0.1
     * Utilise le WebClient de NettyConfig
     */
    @Bean
    public RouterFunction<ServerResponse> gatewayRoutes(
            WebClient webClient,
            com.restart.gateway_service.routing.RoutesProduitProperties routesProduit) {

        return route()
            // Route: /.well-known/jwks.json  interface-service (decouverte des cles)
            //
            // LE DEFAUT CORRIGE : cette route proxifiait vers AUTH-SERVICE, qui
            // ne sert aucun chemin `/.well-known`. L'autorite JWT de la
            // plateforme est interface-service, seul detenteur des cles privees
            // (DevKeyManagementController) ; auth-service ne fait que CONSOMMER
            // le JWKS, par InterfaceServiceClient.
            //
            // Le chemin standard rendait donc une erreur. Rien ne le signalait :
            // une route qui existe et ne mene nulle part est indistinguable d'un
            // chemin inexistant. Et le chemin explicite
            // `/dev/.well-known/jwks.json` fonctionnait par une route YAML, donc
            // les services ne s'en plaignaient pas.
            //
            // CheminCible ramene ce chemin sur `/dev/.well-known/jwks.json`, le
            // chemin reellement servi — le controleur porte
            // `@RequestMapping("/dev")`. Le routeur et le filtre de signature
            // lisent la MEME transformation, donc ils ne peuvent pas diverger.
            .GET("/.well-known/jwks.json", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))

            // ==============================================================
            // La documentation OpenAPI de chaque service
            // ==============================================================
            // `/api/v1/docs/<service>` est ramene par CheminCible sur
            // `/v3/api-docs`, le chemin servi par springdoc dans chaque service.
            //
            // GET SEULEMENT : un document OpenAPI se lit. Ouvrir POST, PUT ou
            // DELETE ici n'ajouterait aucune fonction et offrirait une surface
            // d'ecriture vers un chemin que personne ne surveille.
            //
            // Ces chemins sont SIGNES comme les autres : les services
            // n'exemptent la documentation que du jeton, jamais de la signature.
            // Elle n'est donc lisible qu'a travers cette passerelle, et
            // `DocumentationBasicAuthWebFilter` y controle qui peut la lire.
            .GET("/api/v1/docs/auth", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
            .GET("/api/v1/docs/interface", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
            .GET("/api/v1/docs/users", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", userServiceCircuitBreaker))
            .GET("/api/v1/docs/media", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
            .GET("/api/v1/docs/quotas", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
            .GET("/api/v1/docs/settings", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
            .GET("/api/v1/docs/security", request -> proxyRequestWithCircuitBreaker(request, webClient, "security-service", defaultCircuitBreaker))

            // Route: /api/v1/sms/accuses/** notification-service (accuses SMS)
            //
            // Pointait vers auth-service, qui ne porte plus ce controleur : le
            // sous-systeme SMS est passe dans notification-service. Laisser
            // cette route aurait rendu 404 sur CHAQUE accuse de reception, et
            // le symptome aurait ete silencieux — AfrikSMS n'alerte personne
            // quand son rappel echoue, les accuses auraient simplement cesse
            // d'arriver et les envois seraient restes « sans statut connu ».
            //
            // L'URL declaree chez AfrikSMS ne change PAS : le chemin public est
            // identique, seule la cible interne differe.
            //
            // Declaree dans le RouterFunction et non en YAML : le
            // RouterFunctionMapping de Spring a une priorite plus forte que le
            // RoutePredicateHandlerMapping de Spring Cloud Gateway, donc une
            // route YAML seule serait masquee des qu'un chemin du
            // RouterFunction la recouvrirait. Ici il n'y a pas de recouvrement,
            // mais la coherence vaut mieux que la chance.
            //
            // GET et POST : typeNotification vaut 1 (POST) ou 2 (GET) chez
            // AfrikSMS, et ce reglage vit de leur cote.
            .nest(path("/api/v1/sms/accuses/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
            )

            // ---------------------------------------------------------------
            // auth-service : trois surfaces, trois prefixes publics
            //
            // auth-service et interface-service exposent TOUS LES DEUX /admin/**
            // et /auth/**. Le retrait du prefixe /api/v1 ne suffit donc pas a
            // les distinguer : les chemins publics ci-dessous sont distincts, et
            // CheminCible les ramene sur le chemin reel d'auth-service.
            //
            // interface-service garde /api/v1/auth/** et /api/v1/admin/** : son
            // contrat d'URL ne change pas.
            // ---------------------------------------------------------------

            // /api/v1/auth-admin/**  ->  auth-service  /admin/**
            .nest(path("/api/v1/auth-admin/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
            )

            // /api/v1/auth-sdk/**  ->  auth-service  /auth/**
            .nest(path("/api/v1/auth-sdk/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
            )

            // /api/v1/auth-users/**  ->  auth-service  /auth-users/**  (sans reecriture)
            .nest(path("/api/v1/auth-users/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
            )

            // /api/v1/oauth2/**  ->  auth-service  /oauth2/**  (sans reecriture)
            //
            // Point d'entree jetons OAuth2 « machine a machine » (flot
            // client_credentials). POST seul : la RFC 6749 §3.2 n'accepte que
            // POST sur le point d'entree jetons. Declare AVANT /api/v1/auth/**
            // (interface-service) ; les deux prefixes sont des segments distincts,
            // l'ordre est donc sans incidence, mais la proximite est volontaire.
            .nest(path("/api/v1/oauth2/**"), builder -> builder
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "auth-service", authServiceCircuitBreaker))
            )

            // Route: /api/v1/auth/** interface-service via Consul (avec Circuit Breaker)
            .nest(path("/api/v1/auth/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/users/** user-service via Consul (avec Circuit Breaker)
            .nest(path("/api/v1/users/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", userServiceCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", userServiceCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", userServiceCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", userServiceCircuitBreaker))
            )
            // Route: /api/v1/media/** media-service via Consul (avec Circuit Breaker)
            .nest(path("/api/v1/media/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/quotas/** quotas-service via Consul (avec Circuit Breaker)
            .nest(path("/api/v1/quotas/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/settings/** setting-service via Consul (avec Circuit Breaker)
            .nest(path("/api/v1/settings/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
            )
            .nest(path("/api/v1/geo/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "geo-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "geo-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "geo-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "geo-service", defaultCircuitBreaker))
            )
            .nest(path("/api/v1/payments/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/security-admin/** security-service
            //
            // Cette route n'existait pas, et c'etait le defaut : security-service
            // etait complet, teste, configure — et route par AUCUN des deux
            // mecanismes. Ses sept endpoints restaient injoignables, et rien ne
            // le signalait puisque la passerelle rend 404, indistinguable d'un
            // chemin inexistant.
            //
            // Le prefixe public est identique au chemin interne : CheminCible
            // retire /api/v1 et n'a aucune reecriture a appliquer, car
            // /security-admin ne collisionne avec rien.
            .nest(path("/api/v1/security-admin/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "security-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "security-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "security-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "security-service", defaultCircuitBreaker))
            )
            // La boite de reception de notification-service, ET les appareils.
            //
            // CETTE ROUTE A ETE ECARTEE D'ICI SUR UNE PREMISSE FAUSSE.
            //
            // Le commentaire qu'elle remplace disait : « une route YAML pour le
            // MEME chemin existe deja, et le RouterFunctionMapping la
            // masquerait ; les deux routes de ce service vivent donc en YAML ».
            // Les deux affirmations etaient fausses.
            //
            // Ce module ne declare PAS spring-cloud-starter-gateway. Il n'y a
            // donc aucun RoutePredicateHandlerMapping, aucun second mecanisme
            // de routage, et rien a masquer : ce RouterFunction est le SEUL
            // routage de la passerelle. Les onze routes ecrites en YAML etaient
            // inertes — pour deux raisons independantes, d'ailleurs, puisque le
            // bloc etait de surcroit ecrit sous la clef `geolocation:` et non
            // sous `spring:`.
            //
            // Consequence mesuree le 2026-11-10 : /api/v1/notifications/**
            // n'etait route NULLE PART. La boite de reception, et les quatre
            // endpoints d'enregistrement d'appareil qui portent les
            // notifications push mobiles, etaient injoignables a travers la
            // passerelle — c'est-a-dire par le seul chemin qu'un client a.
            //
            // Trois garde-fous lisaient pourtant ces routes comme reelles, en
            // analysant le YAML ligne par ligne : une lecture de TEXTE ne peut
            // pas voir qu'une clef est au mauvais endroit, ni qu'aucun moteur
            // ne la lira.
            .nest(path("/api/v1/notifications/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
            )
            // Le flux temps reel N'EST PAS ici, et ne peut pas l'etre.
            //
            // `/api/v1/notifications-flux` est une montee en protocole
            // WebSocket, et ce RouterFunction proxifie avec WebClient, qui ne
            // sait pas la faire. Il est servi par RelaisWebSocket, un WebFilter
            // dedie de ce module, place en dernier dans la chaine externe pour
            // disposer des claims valides et de la signature deja posee.
            //
            // Son chemin porte un tiret et non un segment sous
            // `/notifications/`, pour que la route ci-dessus ne puisse pas le
            // capter.
            // La surface developpeur d'interface-service, qui n'etait routee
            // nulle part.
            //
            // Deux prefixes declares par CheminCible, declares en YAML inerte,
            // et servis par aucune route. Le commentaire de la route
            // `/.well-known/jwks.json` ci-dessus affirmait d'ailleurs que le
            // chemin explicite « fonctionnait par une route YAML » : il ne
            // fonctionnait pas, et personne ne s'en plaignait parce que les
            // services demandent le JWKS en direct, de service a service.
            .nest(path("/api/v1/developers/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
            )
            .nest(path("/api/v1/projects/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
            )
            // L'EFFACEMENT RGPD DES DEVELOPPEURS, ROUTE PAR RIEN.
            //
            // DeveloperErasureController sert POST /dev/erasure/me, sous
            // isAuthenticated(). Il n'etait declare ni dans le RouterFunction,
            // ni dans CheminCible, ni meme dans le YAML inerte : un developpeur
            // n'avait AUCUN moyen de demander l'effacement de son compte a
            // travers la passerelle, et la passerelle rend 404 — indistinguable
            // d'un chemin inexistant.
            //
            // Ce n'est pas une surface comme une autre. L'article 17 du RGPD
            // fait de l'effacement un droit exercable par la personne ; un
            // endpoint injoignable rend ce droit inexistant en pratique, et
            // l'ecart etait deja releve dans le constat de conformite du depot.
            //
            // POST SEULEMENT, parce que c'est la seule methode du controleur.
            // Ouvrir GET, PUT ou DELETE ici n'ajouterait aucune fonction et
            // offrirait une surface vers un chemin que personne ne surveille —
            // meme raisonnement que pour la documentation OpenAPI.
            //
            // Aucune reecriture : le chemin public est identique au chemin
            // interne, et CheminCible ne retire /api/v1 que s'il est present.
            .nest(path("/dev/erasure/**"), builder -> builder
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
            )
            // LES DEUX CHEMINS /dev NE SONT PAS ROUTES, ET C'EST VERIFIE.
            //
            // Je les avais ajoutes ici avec les trois precedents, puisque
            // CheminCible les declarait et que le YAML inerte pretendait les
            // servir. Les avoir routes a permis de mesurer ce qu'ils valent,
            // et la reponse est : rien.
            //
            // `/dev/auth/**` NE CORRESPOND A AUCUN CONTROLEUR. interface-service
            // n'a que deux surfaces sous /dev — DevKeyManagementController
            // (@RequestMapping("/dev")) et DeveloperErasureController
            // ("/dev/erasure"). Sa chaine de securite ouvre pourtant six
            // chemins /dev/auth/* en permitAll : six regles qui protegent des
            // chemins inexistants. La route YAML visait la meme surface vide.
            //
            // `/dev/.well-known/jwks.json` existe, lui, mais il est DEJA
            // joignable : la route `/.well-known/jwks.json` ci-dessus est
            // ouverte par la passerelle, et CheminCible la ramene precisement
            // sur ce chemin. Mesure a travers la passerelle : 200, une cle
            // publiee. Router le chemin explicite en plus ajouterait un SECOND
            // chemin public vers le meme document, pour aucun gain.
            //
            // Les deux prefixes sont donc retires de CheminCible plutot que
            // routes. Un prefixe qui ne designe rien fait croire qu'une
            // maintenance protege un chemin, et masque le fait que le vrai
            // chemin n'est pas couvert.
            // Surfaces d'administration de quotas-service et setting-service.
            //
            // Elles n'etaient routees nulle part, et /api/v1/admin/** les
            // envoyait a interface-service, qui ne porte ni /admin/quotas ni
            // /admin/settings : quatre endpoints rendaient 404.
            //
            // AVANT la route generale /api/v1/admin/**, comme les chemins de
            // media-service juste en dessous.
            // LES ROUTES PRODUIT (place de marche, commandes, et tout service
            // d'un autre projet) ne sont PLUS codees ici : la base est agnostique
            // au projet. Elles sont declarees en configuration
            // (`gateway.produit.routes`) et construites a CETTE position — donc
            // AVANT la route generale /api/v1/admin/** plus bas, pour qu'un
            // /api/v1/admin/<produit> parte vers son service et non vers
            // interface-service. CheminCible les resout au meme endroit
            // (enregistrerRoutesProduit), et RoutageCoherentTest verifie l'accord.
            .add(construireRoutesProduit(webClient, routesProduit))
            .nest(path("/api/v1/admin/quotas/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "quotas-service", defaultCircuitBreaker))
            )
            .nest(path("/api/v1/admin/settings/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "setting-service", defaultCircuitBreaker))
            )
            .nest(path("/api/v1/admin/payments/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "payment-service", defaultCircuitBreaker))
            )
            // Administration de la LOGISTIQUE : flotte (vehicules/livreurs),
            // validation des dossiers, partenaires, dispatch.
            //
            // Meme piege que quotas/settings/payments ci-dessus : sans cette
            // route, /api/v1/admin/deliveries/** tombe sur la route generale
            // /api/v1/admin/** -> interface-service, qui ne porte PAS ces chemins
            // -> 404 (p. ex. /admin/deliveries/fleet/validation/vehicules). On la
            // place donc AVANT la route generale : la premiere qui correspond gagne.
            //
            // PATCH n'est pas route (voir plus bas) : les changements d'etat de
            // delivery passent par POST.
            .nest(path("/api/v1/admin/deliveries/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "delivery-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "delivery-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "delivery-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "delivery-service", defaultCircuitBreaker))
            )
            // Administration du SMS : solde chez le fournisseur, et declaration
            // de l'URL de rappel des accuses.
            //
            // Cette surface n'etait routee NULLE PART quand elle vivait dans
            // auth-service : AdminSmsController repondait sur /admin/sms, et
            // /api/v1/admin/** part vers interface-service, qui ne porte pas ce
            // chemin. Les deux endpoints rendaient donc 404 — dont celui qui
            // releve le solde, c'est-a-dire le seul moyen de voir venir un
            // credit epuise. Un credit epuise ne produit aucune erreur HTTP :
            // l'envoi repond 200 avec un code de refus.
            //
            // AVANT la route generale /api/v1/admin/**, comme quotas et
            // settings juste au-dessus : la premiere route qui correspond gagne.
            .nest(path("/api/v1/admin/sms/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
            )
            // Administration des TEXTES de notification : correction a chaud des
            // modeles, sans livraison.
            //
            // Meme raison d'etre ici que la route SMS juste au-dessus, et meme
            // piege evite : /api/v1/admin/** part vers interface-service, qui ne
            // porte pas /admin/modeles. Sans cette route, les trois endpoints
            // rendraient 404 — une API d'administration ecrite, testee, et
            // injoignable.
            //
            // AVANT la route generale /api/v1/admin/** : la premiere route qui
            // correspond gagne.
            //
            // GET, PUT et DELETE seulement, parce que le controleur n'expose que
            // ces trois methodes. Ouvrir POST acheminerait une methode qu'aucun
            // gestionnaire ne sert, donc un 405 venu du service au lieu d'un 404
            // venu de la passerelle — plus difficile a diagnostiquer, pour
            // aucun gain.
            .nest(path("/api/v1/admin/modeles/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
            )
            // L'envoi de notifications depuis l'administration.
            //
            // AVANT /api/v1/admin/**, comme la route des modeles juste
            // au-dessus et pour la meme raison : la route generale envoie
            // /api/v1/admin/** a interface-service, qui ne porte pas cette
            // surface. Declarer la route APRES la rendrait 404 — indistinguable
            // d'un endpoint inexistant.
            //
            // POST SEULEMENT : les deux endpoints de AdminEnvoiController
            // envoient. Ouvrir GET ou DELETE ici offrirait une surface vers des
            // chemins que personne ne sert.
            .nest(path("/api/v1/admin/notifications/**"), builder -> builder
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "notification-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/files/** user-service (photos de profil)
            //
            // Cette route n'existait NULLE PART, et le chemin etait pourtant
            // celui que l'API rend aux clients : POST /users/me/profile-picture
            // repond un `profilePictureUrl` construit sur `file.base.url`.
            //
            // Trois raisons independantes rendaient cette URL injoignable :
            // elle n'etait routee par aucun des deux mecanismes ; elle designait
            // le port du service (8083), que l'exterieur ne peut pas atteindre ;
            // et elle portait le prefixe /api/v1, que le controleur n'attend pas
            // — un appel direct aurait donc rendu 404 lui aussi.
            //
            // Une photo de profil enregistree etait donc inaffichable, et rien
            // ne le signalait : l'envoi repondait 200 avec une URL d'apparence
            // valide.
            //
            // GET seulement : l'ecriture passe par /users/me/profile-picture,
            // qui valide le type et le plafond de taille. Ouvrir POST ici
            // donnerait un second chemin d'ecriture sans ces controles.
            .nest(path("/api/v1/files/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/admin/users/** user-service
            //
            // Cette route n'existait pas ici, et c'etait le defaut : elle etait
            // declaree en YAML (`id: user-admin`), ou le RouterFunction la
            // masquait. Le RouterFunctionMapping de Spring a une priorite plus
            // forte que le RoutePredicateHandlerMapping de Spring Cloud
            // Gateway, donc la route generale /api/v1/admin/** ci-dessous
            // capturait /api/v1/admin/users/** et l'envoyait a
            // interface-service, qui ne porte pas cette surface.
            //
            // Toute l'administration des comptes — blocage, bannissement,
            // suspension, revocation, retablissement, listes — etait donc
            // injoignable depuis la passerelle. Rien ne le signalait : la
            // reponse etait un 404, indistinguable d'un chemin inexistant.
            //
            // AVANT /api/v1/admin/**, comme les chemins de quotas-service,
            // setting-service et media-service.
            .nest(path("/api/v1/admin/users/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "user-service", defaultCircuitBreaker))
            )
            // Routes spécifiques AVANT la route générale (ordre important!)
            // Route: /api/v1/admin/document-types/** media-service via Consul (endpoints admin)
            .nest(path("/api/v1/admin/document-types/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/admin/role-requirements/** media-service via Consul (endpoints admin)
            .nest(path("/api/v1/admin/role-requirements/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
            )
            // Route: /api/v1/admin/documents/** media-service via Consul (endpoints admin)
            .nest(path("/api/v1/admin/documents/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "media-service", defaultCircuitBreaker))
            )
            // Route générale: /api/v1/admin/** interface-service via Consul (Interface Admin Console)
            // DOIT être APRÈS les routes spécifiques pour éviter de les capturer
            .nest(path("/api/v1/admin/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
            )
            // Gestion des clés de signature JWT — DevKeyManagementController
            // d'interface-service (@RequestMapping("/dev"), chemin réel
            // /dev/admin/keys/**). CheminCible retire /api/v1, donnant
            // /dev/admin/keys/**. NON public : un JWT est requis à la passerelle,
            // et interface-service exige en plus le rôle SUPER_ADMIN.
            .nest(path("/api/v1/dev/admin/keys/**"), builder -> builder
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, "interface-service", defaultCircuitBreaker))
            )
            // La console de secours (« bris de glace », MaintenanceController,
            // /maintenance/**) n'est VOLONTAIREMENT PAS routée ici. C'est un
            // endpoint privilégié (remplacer les identifiants admin, régénérer
            // le TOTP) : l'exposer en permanence sur la passerelle publique en
            // ferait une cible Internet permanente, où un seul secret séparerait
            // un attaquant de la prise de contrôle du compte admin. Le « bris de
            // glace » est HORS-BANDE : interface-service le laisse joindre en
            // LOOPBACK uniquement (GatewayAccessFilter), depuis son propre hôte.
            // Voir scripts/recuperation-admin.sh.

            // Catalogue d'endpoints d'un service, pour l'ecran de maintenance.
            //
            // Endpoint LOCAL (non proxifie) : il lit la documentation OpenAPI du
            // service demande (/v3/api-docs, atteint avec une signature HMAC
            // fraiche) et en rend la liste allegee chemins/methodes, pour que
            // l'administrateur choisisse un endpoint a couper sans le taper.
            //
            // Pourquoi ICI et non dans security-service : /v3/api-docs n'est
            // lisible que signe, et seule la passerelle signe. Elle appelle sa
            // propre logique de signature sans repasser par le bord, donc sans
            // l'authentification HTTP Basic de la documentation, et atteint
            // N'IMPORTE quel service par son nom Consul — y compris ceux qui
            // n'ont pas de route /api/v1/docs publique.
            //
            // JWT requis a la passerelle ; le ROLE administrateur est verifie
            // dans le handler, car cet endpoint ne traverse aucun service aval
            // qui le ferait a sa place.
            .GET("/api/v1/maintenance-catalogue",
                    request -> recupererCatalogue(request, webClient))
            // Sante agregee de la plateforme pour le panneau d'administration.
            // Meme raison d'etre ici que le catalogue : la passerelle atteint
            // chaque service par Consul, alors que /actuator est ferme au bord.
            // Role administrateur verifie dans le handler.
            .GET("/api/v1/services-sante",
                    request -> recupererSante(request, webClient))
            .build();
    }

    /**
     * Construit les routes PRODUIT depuis la configuration.
     *
     * <p>Code GENERIQUE : aucun nom de projet. Chaque entree de
     * {@code gateway.produit.routes} devient un sous-arbre proxifie (toutes
     * methodes) vers son service, avec le disjoncteur par defaut. La base sans
     * config produit rend un routeur vide, qui ne capte rien. Appele a la
     * position des anciennes routes market/order — donc avant la route generale
     * /api/v1/admin/** — pour que l'ordre des prefixes admin produit tienne
     * (voir {@link com.restart.gateway_service.routing.CheminCible}).
     */
    private RouterFunction<ServerResponse> construireRoutesProduit(
            WebClient webClient,
            com.restart.gateway_service.routing.RoutesProduitProperties routesProduit) {
        // Base pure (aucune route produit) : routeur NEUTRE qui n'associe jamais.
        // route().build() leverait « No routes registered » sur une liste vide ;
        // une RouterFunction qui rend Mono.empty() laisse simplement la requete
        // continuer vers les routes suivantes de la chaine.
        if (routesProduit.routes().isEmpty()) {
            return request -> reactor.core.publisher.Mono.empty();
        }
        var builder = route();
        for (var routeProduit : routesProduit.routes()) {
            final String service = routeProduit.service();
            builder.nest(path(routeProduit.chemin() + "/**"), b -> b
                .GET("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, service, defaultCircuitBreaker))
                .POST("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, service, defaultCircuitBreaker))
                .PUT("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, service, defaultCircuitBreaker))
                .PATCH("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, service, defaultCircuitBreaker))
                .DELETE("/**", request -> proxyRequestWithCircuitBreaker(request, webClient, service, defaultCircuitBreaker)));
        }
        return builder.build();
    }

    /**

     * Proxifie la requête avec Circuit Breaker pour protection contre cascading failures
     * Utilise l'opérateur réactif de Resilience4j (100% non-bloquant)
     */
    private Mono<ServerResponse> proxyRequestWithCircuitBreaker(
            org.springframework.web.reactive.function.server.ServerRequest request,
            WebClient webClient,
            String serviceName,
            CircuitBreaker circuitBreaker) {

        // Utilisation de l'opérateur réactif CircuitBreakerOperator
        // au lieu de .block() qui bloquait le thread Netty
        return proxyRequest(request, webClient, serviceName)
            // DELAI MAXIMAL, a l'INTERIEUR du disjoncteur.
            //
            // Il n'y en avait aucun, et le disjoncteur ci-dessous etait donc
            // AVEUGLE au cas de panne le plus courant : un service aval FIGE —
            // pas tombe, fige — ne produit aucun signal terminal, donc rien a
            // compter, donc le disjoncteur ne s'ouvre jamais. Les requetes
            // s'accumulaient au Gateway sans aboutir ni echouer.
            //
            // L'ordre importe : pose a l'exterieur du disjoncteur, le delai
            // n'aurait pas davantage fourni d'echec a compter. A l'interieur,
            // chaque tentative se termine franchement, et le disjoncteur peut
            // enfin decider d'arreter d'essayer.
            //
            // Ce Gateway porte TOUT le trafic de la plateforme : c'est le
            // dernier endroit ou un appel sortant non borne devait subsister.
            .timeout(delaiDeProxification)
            .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
            .onErrorResume(io.github.resilience4j.circuitbreaker.CallNotPermittedException.class, error -> {
                log.warn("Circuit Breaker [{}] is OPEN - rejecting request to {}",
                    serviceName, request.path());
                return ServerResponse.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(String.format(
                        "{\"error\":\"Service %s temporarily unavailable\",\"message\":\"Circuit breaker is open - too many failures\"}",
                        serviceName
                    ));
            })
            .onErrorResume(error -> {
                // Le MESSAGE de l'erreur n'est plus renvoye au client.
                //
                // Il etait interpole dans le corps de la reponse 503. Or le
                // message d'une exception WebClient contient l'URI appelee,
                // donc l'adresse et le port de l'instance aval resolue par
                // Consul : la topologie interne partait au client a chaque
                // panne. Elle reste dans le journal, qui n'est pas public.
                log.error("Proxification vers {} en echec : {}",
                    serviceName, error.getClass().getSimpleName(), error);
                return ServerResponse.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(String.format(
                        "{\"error\":\"Service %s temporarily unavailable\"}", serviceName));
            });
    }

    /**
     * Rend la liste allegee des endpoints d'un service, lue dans sa
     * documentation OpenAPI, pour l'ecran de maintenance par endpoint.
     *
     * <p>Voir la route {@code /api/v1/maintenance-catalogue} pour le pourquoi de
     * l'hebergement ici. Garde-fous : role administrateur exige (le JWT seul ne
     * suffit pas), et service limite aux noms Consul reellement routes (anti-SSRF
     * — on ne forge une requete signee que vers un service connu).
     */
    private Mono<ServerResponse> recupererCatalogue(
            org.springframework.web.reactive.function.server.ServerRequest request,
            WebClient webClient) {

        Claims claims = validatedClaims(request);
        String role = JwtClaimsReader.primaryRole(claims);
        if (role == null || !role.toUpperCase(java.util.Locale.ROOT).contains("ADMIN")) {
            return ServerResponse.status(403)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"errorCode\":\"MAINT_CATALOGUE_REFUSE\","
                            + "\"message\":\"Role administrateur requis\"}");
        }

        String service = request.queryParam("service").orElse("");
        if (!servicesConnus().contains(service)) {
            return ServerResponse.badRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"errorCode\":\"MAINT_CATALOGUE_SERVICE_INCONNU\","
                            + "\"message\":\"Service inconnu\"}");
        }

        // /v3/api-docs n'est exempte que du jeton, jamais de la signature : on la
        // forge comme GatewaySignatureFilter le ferait, sur le chemin REEL recu
        // par le service.
        String targetPath = "/v3/api-docs";
        String timestamp = String.valueOf(System.currentTimeMillis());
        String requestId = java.util.UUID.randomUUID().toString();
        String donnees = hmacSignatureUtil.buildSignatureData(timestamp, targetPath, "GET", requestId);
        String signature = hmacSignatureUtil.generateSignature(gatewaySecretKey, donnees);
        String clientIp = clientIpResolver.resolve(request.exchange());

        return choixDInstance.pour(service)
                .flatMap(instance -> webClient.get()
                        .uri(java.net.URI.create(instance.getUri().toString() + targetPath))
                        .header("X-Gateway-Timestamp", timestamp)
                        .header("X-Gateway-Signature", signature)
                        .header("X-Gateway-Request-Id", requestId)
                        .header("X-Gateway-Source", "spring-cloud-gateway")
                        .header("X-Forwarded-For", clientIp)
                        .retrieve()
                        .bodyToMono(String.class)
                        .map(GatewayRoutesConfig::extraireEndpoints)
                        .flatMap(liste -> ServerResponse.ok()
                                .contentType(MediaType.APPLICATION_JSON)
                                .bodyValue(liste))
                        .onErrorResume(erreur -> {
                            // Un service sans springdoc, ou une doc illisible, ne
                            // doit pas faire echouer l'ecran : liste vide, et
                            // l'interface bascule en saisie manuelle du motif.
                            log.warn("Catalogue OpenAPI indisponible pour {} : {}",
                                    service, erreur.getClass().getSimpleName());
                            return ServerResponse.ok()
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .bodyValue("[]");
                        }))
                .switchIfEmpty(ServerResponse.ok()
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue("[]"));
    }

    /**
     * Agrege l'etat de sante de chaque service pour le panneau d'administration :
     * statut global et detail des composants (base, Redis, Consul, disque…), lus
     * dans le {@code /actuator/health} de chaque service.
     *
     * <p>Heberge ici pour la meme raison que le catalogue : la passerelle atteint
     * n'importe quel service par Consul, alors que {@code /actuator} est ferme au
     * bord. Role administrateur exige. L'{@code /actuator/health} d'une instance
     * est ouvert en appel DIRECT (il ne traverse pas la garde de bord), donc
     * aucune signature n'est forgee ici. {@code exchangeToMono} lit le corps meme
     * sur un 503 : un service DOWN rend precisement un 503 porteur du detail.
     */
    private Mono<ServerResponse> recupererSante(
            org.springframework.web.reactive.function.server.ServerRequest request,
            WebClient webClient) {

        Claims claims = validatedClaims(request);
        String role = JwtClaimsReader.primaryRole(claims);
        if (role == null || !role.toUpperCase(java.util.Locale.ROOT).contains("ADMIN")) {
            return ServerResponse.status(403)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"errorCode\":\"SANTE_REFUSE\",\"message\":\"Role administrateur requis\"}");
        }

        return reactor.core.publisher.Flux.fromIterable(new java.util.TreeSet<>(servicesConnus()))
                .flatMap(service -> santeDunService(service, webClient))
                .collectList()
                .flatMap(noeuds -> {
                    com.fasterxml.jackson.databind.node.ArrayNode sortie = LECTEUR_JSON.createArrayNode();
                    noeuds.forEach(sortie::add);
                    return ServerResponse.ok()
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(sortie.toString());
                });
    }

    /** Sante d'UN service : resolution Consul puis lecture de son actuator/health. */
    private Mono<com.fasterxml.jackson.databind.node.ObjectNode> santeDunService(
            String service, WebClient webClient) {
        return choixDInstance.pour(service)
                .flatMap(instance -> {
                    String adresse = instance.getHost() + ":" + instance.getPort();
                    // L'actuator a MIGRE sur un port de management dedie, hors de
                    // la chaine JWT (voir application-dev.yml, management.server.port
                    // = "1${server.port}" : 8082 -> 18082). Consul, lui, enregistre
                    // le service a son port PRINCIPAL (getPort()/getUri()) et ne
                    // vise le port de management que pour SON controle de sante.
                    // Sonder getUri()/actuator/health taperait donc le port
                    // principal, ou l'actuator n'est plus : 404 (ou 500 la ou le
                    // port principal rend encore une chaine de securite). On derive
                    // le port de management EXACTEMENT comme la config, en
                    // prefixant « 1 » au port principal.
                    java.net.URI base = instance.getUri();
                    int portManagement = Integer.parseInt("1" + instance.getPort());
                    java.net.URI sonde = java.net.URI.create(
                            base.getScheme() + "://" + base.getHost() + ":"
                                    + portManagement + "/actuator/health");
                    return webClient.get()
                            .uri(sonde)
                            .exchangeToMono(reponse -> reponse.bodyToMono(String.class)
                                    .map(json -> noeudSante(service, adresse, json)))
                            .onErrorResume(erreur -> {
                                log.warn("Sante indisponible pour {} : {}",
                                        service, erreur.getClass().getSimpleName());
                                return Mono.just(noeudIndispo(service, adresse, "INJOIGNABLE"));
                            });
                })
                // Aucune instance enregistree : le service n'est pas la.
                //
                // DEUX formes de « pas d'instance », et il faut les DEUX : selon
                // l'equilibreur, `pour()` rend soit un Mono VIDE (switchIfEmpty),
                // soit une ERREUR « Aucune instance disponible » (onErrorResume).
                // Sans ce second filet, un seul service a terre (quotas-service,
                // faute de Cassandra) faisait ECHOUER tout le fan-out, donc tout
                // le panneau. Ce handler ne doit JAMAIS lever : il emet un noeud
                // par service, coute que coute.
                .switchIfEmpty(Mono.just(noeudIndispo(service, null, "ABSENT")))
                .onErrorResume(erreur -> {
                    log.warn("Sante: pas d'instance joignable pour {} : {}",
                            service, erreur.getClass().getSimpleName());
                    return Mono.just(noeudIndispo(service, null, "ABSENT"));
                });
    }

    /** Transforme un corps actuator/health en {service, adresse, statut, composants[]}. */
    private static com.fasterxml.jackson.databind.node.ObjectNode noeudSante(
            String service, String adresse, String healthJson) {
        com.fasterxml.jackson.databind.node.ObjectNode noeud = LECTEUR_JSON.createObjectNode();
        noeud.put("service", service);
        noeud.put("adresse", adresse);
        try {
            com.fasterxml.jackson.databind.JsonNode racine = LECTEUR_JSON.readTree(healthJson);
            noeud.put("statut", racine.path("status").asText("INCONNU"));
            com.fasterxml.jackson.databind.node.ArrayNode composants = LECTEUR_JSON.createArrayNode();
            com.fasterxml.jackson.databind.JsonNode comps = racine.get("components");
            if (comps != null && comps.isObject()) {
                var it = comps.fields();
                while (it.hasNext()) {
                    var entree = it.next();
                    com.fasterxml.jackson.databind.node.ObjectNode c = LECTEUR_JSON.createObjectNode();
                    c.put("nom", entree.getKey());
                    c.put("statut", entree.getValue().path("status").asText("INCONNU"));
                    composants.add(c);
                }
            }
            noeud.set("composants", composants);
        } catch (Exception illisible) {
            noeud.put("statut", "INCONNU");
            noeud.set("composants", LECTEUR_JSON.createArrayNode());
        }
        return noeud;
    }

    /** Service injoignable ou absent : un noeud sans composants, au statut explicite. */
    private static com.fasterxml.jackson.databind.node.ObjectNode noeudIndispo(
            String service, String adresse, String statut) {
        com.fasterxml.jackson.databind.node.ObjectNode noeud = LECTEUR_JSON.createObjectNode();
        noeud.put("service", service);
        if (adresse != null) {
            noeud.put("adresse", adresse);
        } else {
            noeud.putNull("adresse");
        }
        noeud.put("statut", statut);
        noeud.set("composants", LECTEUR_JSON.createArrayNode());
        return noeud;
    }

    /**
     * Extrait de la documentation OpenAPI la liste {@code [{chemin, methodes[]}]}.
     *
     * <p>Les chemins sont ceux de la documentation du service — les coordonnees
     * internes, {@code /orders/{id}} — exactement celles ou une regle de
     * maintenance par chemin est exprimee et rapprochee par le gateway. Seules
     * les operations HTTP sont retenues (les champs {@code parameters},
     * {@code summary}… d'un chemin sont ignores).
     */
    private static String extraireEndpoints(String openApiJson) {
        try {
            com.fasterxml.jackson.databind.JsonNode racine = LECTEUR_JSON.readTree(openApiJson);
            com.fasterxml.jackson.databind.JsonNode paths = racine.get("paths");
            com.fasterxml.jackson.databind.node.ArrayNode sortie = LECTEUR_JSON.createArrayNode();
            if (paths != null && paths.isObject()) {
                var cheminsIter = paths.fields();
                while (cheminsIter.hasNext()) {
                    var entree = cheminsIter.next();
                    com.fasterxml.jackson.databind.node.ArrayNode methodes =
                            LECTEUR_JSON.createArrayNode();
                    var opsIter = entree.getValue().fieldNames();
                    while (opsIter.hasNext()) {
                        String op = opsIter.next().toLowerCase(java.util.Locale.ROOT);
                        switch (op) {
                            case "get", "post", "put", "patch", "delete" ->
                                    methodes.add(op.toUpperCase(java.util.Locale.ROOT));
                            default -> { }
                        }
                    }
                    if (!methodes.isEmpty()) {
                        com.fasterxml.jackson.databind.node.ObjectNode ligne =
                                LECTEUR_JSON.createObjectNode();
                        ligne.put("chemin", entree.getKey());
                        ligne.set("methodes", methodes);
                        sortie.add(ligne);
                    }
                }
            }
            return LECTEUR_JSON.writeValueAsString(sortie);
        } catch (Exception illisible) {
            log.warn("Documentation OpenAPI illisible : {}", illisible.getClass().getSimpleName());
            return "[]";
        }
    }

    /** Noms Consul reellement routes : garde-fou anti-SSRF du catalogue. */
    private static java.util.Set<String> servicesConnus() {
        return new java.util.HashSet<>(CheminCible.servicesParPrefixe().values());
    }


    /**

     * Proxifie la requête vers le service backend de manière réactive
     * Résout l'instance via Consul Discovery
     *
     * @param request Requête entrante (ServerRequest)
     * @param webClient WebClient standard
     * @param serviceName Nom du service Consul (ex: auth-service)
     * @return Mono<ServerResponse> réponse asynchrone
     */
    /**
     * La chaine de requete a retransmettre, telle que le client l'a ENVOYEE.
     *
     * <h3>Pourquoi le brut, et non {@code getQuery()}</h3>
     *
     * {@code getQuery()} rend la chaine DECODEE. Recollee telle quelle dans
     * l'URL cible, elle change le sens de la requete. Deux consequences,
     * mesurees le 2026-11-13 :
     *
     * <ol>
     *   <li><b>Scission de parametre.</b> Un appelant envoyant UN parametre
     *       dont la valeur contient un ET encode — {@code q=Bazin%26injecte=1}
     *       — voyait la passerelle en transmettre DEUX au service aval :
     *       {@code q=Bazin} et {@code injecte=1}. Tout parametre que le service
     *       lit et que l'appelant ne devrait pas gouverner — une taille de
     *       page, un filtre, un drapeau — devenait atteignable. Le meme
     *       mecanisme vaut pour {@code %3D}.</li>
     *   <li><b>URL malformee.</b> Une valeur portant un pour-cent litteral,
     *       envoyee correctement en {@code %25}, redevenait un {@code %} seul :
     *       {@code URI.create} levait « Malformed escape pair » et la requete
     *       sortait en 503. Chercher « Solde -50% » etait impossible.</li>
     * </ol>
     *
     * <p>En brut, la passerelle retransmet exactement ce qu'elle a recu, et le
     * service decode une fois — comme il le ferait sans intermediaire.
     *
     * <p>{@code XssProtectionWebFilter}, lui, lit bien la forme DECODEE : il
     * doit voir la valeur reelle, sans quoi un {@code %3Cscript%3E} lui
     * echapperait. Les deux lectures sont justes, chacune pour son usage.
     */
    static String chaineDeRequete(java.net.URI uri) {
        String brute = uri == null ? null : uri.getRawQuery();
        return brute == null || brute.isEmpty() ? "" : "?" + brute;
    }

    private Mono<ServerResponse> proxyRequest(
            org.springframework.web.reactive.function.server.ServerRequest request,
            WebClient webClient,
            String serviceName) {

        log.debug("Gateway forwarding: {} {} to {}", request.method(), request.uri(), serviceName);
        // Le message qui annoncait « Adding X-Secret-Key header » a ete retire.
        //
        // Aucun code ne l'ajoutait : l'en-tete a ete sorti du protocole parce
        // qu'il transportait le secret partage a chaque requete, et la
        // signature HMAC prouve la meme chose sans le transmettre. Le journal
        // decrivait donc un comportement disparu — et c'est ce qui coute le plus
        // cher a diagnostiquer, puisqu'il envoie chercher du cote des secrets un
        // refus qui vient d'ailleurs.

        // Le chemin cible vient de CheminCible, la MEME source que
        // GatewaySignatureFilter. Le service en aval recalcule la signature sur
        // le chemin recu : si ces deux endroits divergent, tout est refuse en
        // 403 sans que rien ne designe le chemin comme cause.
        String originalPath = request.path();
        String targetPath = CheminCible.pour(originalPath);
        String queryString = chaineDeRequete(request.uri());

        // Identité issue des claims VALIDÉS par JwtWebFilter (signature RSA vérifiée).
        // Ne jamais re-décoder le payload JWT à la main ici : il ne serait pas vérifié.
        Claims validatedClaims = validatedClaims(request);
        String userId = validatedClaims != null ? validatedClaims.getSubject() : null;
        if (userId != null) {
            log.debug("userId issu des claims validés: {}", userId);
        }

        String clientIp = clientIpResolver.resolve(request.exchange());

        // Version d'API résolue par ApiVersionWebFilter (en amont de la
        // signature). Elle a été effacée du chemin (normalisé en /api/v1) ; on
        // la retransmet au service dans un en-tête gateway-owned. Absente pour
        // les chemins hors /api/v : on ne pose alors rien, le service applique
        // son défaut (v1).
        Object versionApi =
                request.attributes().get(
                        com.restart.gateway_service.filter.ApiVersionWebFilter.API_VERSION_ATTRIBUTE);

        // Détecter si c'est une requête multipart
        String contentType = request.headers().firstHeader("Content-Type");
        boolean isMultipart = contentType != null && contentType.startsWith("multipart/");
        log.debug("Content-Type: {}, isMultipart: {}", contentType, isMultipart);

        // Résoudre l'instance du service via Consul Discovery
        return choixDInstance.pour(serviceName)
            .flatMap(instance -> {
                // Construire l'URI complète avec l'instance résolue
                String fullUri = instance.getUri().toString() + targetPath + queryString;

                log.debug("Proxification vers: {}", fullUri);

                // Proxifier la requête de manière réactive
                return webClient
                    .method(request.method())
                    // uri(URI) et NON uri(String).
                    //
                    // La surcharge String traite son argument comme un GABARIT
                    // d'URI et ré-encode le pourcent. Mesuré par
                    // UriDeProxificationTest :
                    //
                    //   uri(String) -> /admin/accounts/%252B22399999999/...
                    //   uri(URI)    -> /admin/accounts/%2B22399999999/...
                    //
                    // Le Gateway SIGNE le chemin avant de proxifier. En
                    // ré-encodant, il émettait un chemin différent de celui
                    // qu'il venait de signer : il contredisait sa propre
                    // signature. Tout échappement pourcent dans un chemin
                    // cassait donc la requête — y compris le %2B d'un numéro de
                    // téléphone, c'est-à-dire ce que produit n'importe quel
                    // client HTTP correct, Postman compris.
                    //
                    // Constaté sur les trois services routés, avec des symptômes
                    // differents qui masquaient la cause commune : 400 pour
                    // auth-service et interface-service, 503 pour user-service.
                    .uri(java.net.URI.create(fullUri))
                    .headers(headers -> {
                        // Copier les headers de la requête originale (incluant ceux de
                        // GatewaySignatureFilter), en excluant ceux que seul le Gateway
                        // a le droit d'émettre : ils sont réécrits ci-dessous à partir
                        // des claims validés et de l'IP résolue, jamais recopiés depuis
                        // le client.
                        request.headers().asHttpHeaders().forEach((key, value) -> {
                            String cle = key.toLowerCase(java.util.Locale.ROOT);
                            if (!key.equalsIgnoreCase(HttpHeaders.HOST)
                                    && !GATEWAY_OWNED_HEADERS.contains(cle)
                                    // Voir EN_TETES_DE_CONTEXTE_NAVIGATEUR : un
                                    // appel de serveur a serveur n'a pas
                                    // d'origine, et la transmettre faisait
                                    // refuser toute connexion venue d'un
                                    // navigateur.
                                    && !EN_TETES_DE_CONTEXTE_NAVIGATEUR.contains(cle)) {
                                headers.addAll(key, value);
                            }
                        });

                        if (userId != null) {
                            headers.set("X-Auth-User-Id", userId);
                        }

                        String userRole = JwtClaimsReader.primaryRole(validatedClaims);
                        if (userRole != null) {
                            headers.set("X-User-Role", userRole);
                            log.debug("userRole issu des claims validés: {}", userRole);
                        }

                        // Les services en aval décident de journalisation, de
                        // géolocalisation et de blocage à partir de cet en-tête.
                        // Le Gateway est le seul point capable de l'établir
                        // honnêtement : il l'écrase avec l'IP qu'il a résolue.
                        headers.set("X-Forwarded-For", clientIp);

                        // Version d'API résolue au bord. Posée ici, depuis
                        // l'attribut (jamais recopiée du client, voir
                        // GATEWAY_OWNED_HEADERS), pour que le service choisisse
                        // sa v1/v2 sans que le chemin n'ait eu à porter la version.
                        if (versionApi instanceof Integer version) {
                            headers.set("X-API-Version", String.valueOf(version));
                        }
                    })
                    // Streamer le body sans le buffer en mémoire (crucial pour les fichiers volumineux)
                    .body(request.bodyToFlux(org.springframework.core.io.buffer.DataBuffer.class),
                          org.springframework.core.io.buffer.DataBuffer.class)
                    .exchangeToMono(response -> {
                        int statusCode = response.statusCode().value();

                        // Log des erreurs pour le monitoring avec détails par code
                        if (response.statusCode().isError()) {
                            // Les libelles ne DIAGNOSTIQUENT pas : ils nomment
                            // le statut, et rien de plus.
                            //
                            // « 401 -> Token invalide ou expire » etait une
                            // conclusion, pas une observation. Le Gateway ne
                            // sait pas pourquoi le service a repondu 401 : ici,
                            // c'etait un refus d'enrolement du second facteur,
                            // et le journal a envoye deux personnes chercher du
                            // cote des jetons. Un journal qui conclut a tort
                            // coute plus cher qu'un journal muet.
                            String logMessage = switch (statusCode) {
                                case 400 -> " Bad Request";
                                case 401 -> " Unauthorized (motif rendu par le service)";
                                case 403 -> " Forbidden (motif rendu par le service)";
                                case 404 -> " Not Found";
                                case 409 -> " Conflict";
                                case 500 -> " Internal Server Error";
                                case 503 -> " Service Unavailable";
                                default -> statusCode >= 500 ? " Server Error" : " Client Error";
                            };
                            log.warn("{} - {} {} - Status: {}",
                                logMessage, request.method(), request.uri(), statusCode);
                        }

                        if (!response.statusCode().isError()) {
                            log.debug("Success - {} {} - Status: {}",
                                request.method(), request.uri(), statusCode);
                        }

                        // LE DEFAUT CORRIGE : le corps etait relu en `String`
                        // (bodyToMono(String.class)) puis re-emis. Pour une
                        // reponse BINAIRE — un PDF, une image — cela decode les
                        // octets en UTF-8 : chaque octet invalide devient le
                        // caractere de remplacement U+FFFD (EF BF BD), le fichier
                        // gonfle et devient illisible (page blanche). La passerelle
                        // porte TOUT le trafic : le telechargement d'une piece ou
                        // d'une photo passait donc par ce hachoir a binaire.
                        //
                        // On distingue desormais le TEXTE (JSON/XML/text : relu en
                        // String, comportement inchange, dont le repli « {} » sur
                        // corps vide) du BINAIRE (streame tel quel, octet pour
                        // octet, sans jamais le materialiser en chaine).
                        boolean estTextuel = response.headers().contentType()
                            .map(mt -> mt.isCompatibleWith(MediaType.APPLICATION_JSON)
                                    || "text".equalsIgnoreCase(mt.getType())
                                    || mt.isCompatibleWith(MediaType.APPLICATION_XML)
                                    || mt.getSubtype().endsWith("+json")
                                    || mt.getSubtype().endsWith("+xml"))
                            // Pas de Content-Type : on suppose textuel, comme avant.
                            .orElse(true);

                        if (!estTextuel) {
                            // Corps BINAIRE bufferisé en OCTETS (byte[]), puis renvoyé.
                            //
                            // LE DEFAUT CORRIGE (2e passe) : on le STREAMAIT via
                            // `exchangeToMono` + `ServerResponse.body(flux)`. Ce Mono
                            // se termine dès les EN-TETES (le journal logue « Success »
                            // en ~36 ms), mais le corps, lui, ne se terminait jamais
                            // côté client — `fetch().blob()` restait en attente, l'aperçu
                            // tournait indéfiniment. Bufferiser lit tout le corps AVANT
                            // de répondre (comme le faisait la version String qui, elle,
                            // aboutissait), mais en `byte[]` : aucune conversion UTF-8,
                            // donc le binaire reste intact. Les pièces font quelques Mo
                            // au plus — le coût mémoire est négligeable.
                            return response.bodyToMono(byte[].class)
                                .defaultIfEmpty(new byte[0])
                                .flatMap(octets -> ServerResponse
                                    .status(response.statusCode())
                                    .headers(h -> h.addAll(response.headers().asHttpHeaders()))
                                    .contentType(response.headers().contentType()
                                        .orElse(MediaType.APPLICATION_OCTET_STREAM))
                                    .bodyValue(octets));
                        }

                        // Construire la réponse en propageant le status et les headers
                        return response.bodyToMono(String.class)
                            .defaultIfEmpty("")
                            .flatMap(responseBody ->
                                ServerResponse
                                    .status(response.statusCode())
                                    .headers(h -> h.addAll(response.headers().asHttpHeaders()))
                                    .contentType(response.headers().contentType().orElse(MediaType.APPLICATION_JSON))
                                    .bodyValue(responseBody.isEmpty() ? "{}" : responseBody));
                    })
                    .onErrorResume(error -> {
                        // Erreur de CONNEXION a l'amont (refus, DNS/Consul, socket) :
                        // l'appel aval n'a jamais produit de reponse HTTP. Ce n'est
                        // pas une erreur du Gateway lui-meme — 502 Bad Gateway le dit
                        // mieux que 500, et distingue « l'amont est injoignable » de
                        // « le Gateway a plante ».
                        //
                        // Le MESSAGE de l'erreur ne part PLUS au client : getMessage()
                        // d'une exception WebClient porte l'URI appelee, donc l'hote et
                        // le port de l'instance aval resolue par Consul — la topologie
                        // interne fuyait dans le corps a chaque panne (meme defaut que
                        // le handler externe, deja corrige). Il reste au journal, non
                        // public (pentest 2026-12-31).
                        log.error("Gateway unexpected error: {} - {} {}",
                            error.getMessage(), request.method(), request.uri(), error);
                        String errorJson = String.format(
                            "{\"timestamp\":\"%s\",\"status\":502,\"error\":\"Bad Gateway\",\"message\":\"Service amont injoignable\",\"path\":\"%s\"}",
                            java.time.LocalDateTime.now(),
                            request.uri().getPath()
                        );
                        return ServerResponse.status(502)
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(errorJson);
                    });
            })
            .switchIfEmpty(
                // Si aucune instance n'est trouvée
                ServerResponse.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"error\":\"Service " + serviceName + " unavailable\"}")
            );
    }

    /**

     * Récupère les claims JWT déjà VALIDÉS (signature RSA + issuer + audience) par
     * {@link com.restart.gateway_service.security.JwtWebFilter}, publiés dans les
     * attributs d'échange.
     *
     * Remplace l'ancien décodage Base64 manuel du payload : celui-ci n'était pas
     * vérifié, donc n'importe quel token forgé pouvait renseigner X-Auth-User-Id.
     *
     * @return les claims validés, ou null si la requête n'est pas authentifiée
     */
    private Claims validatedClaims(org.springframework.web.reactive.function.server.ServerRequest request) {
        Object attribute = request.attributes().get(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE);
        return attribute instanceof Claims claims ? claims : null;
    }

}
