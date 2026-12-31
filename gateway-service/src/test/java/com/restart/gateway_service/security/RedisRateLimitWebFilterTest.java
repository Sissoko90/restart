package com.restart.gateway_service.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Limitation de debit au Gateway.
 *
 * <h2>Ce que ce filtre protege</h2>
 *
 * {@code /api/v1/auth/**} est plafonne a cinq requetes par minute et par
 * adresse. C'est le seul rempart contre l'essai systematique de mots de passe
 * et contre l'epuisement des codes de verification par SMS — lesquels coutent
 * de l'argent a chaque envoi.
 *
 * <h2>Le defaut corrige</h2>
 *
 * L'expiration de la cle de comptage n'etait posee que lorsque le compteur
 * valait 1. Si cet appel echouait, la cle survivait <b>sans expiration</b> :
 * les appels suivants n'y repassaient jamais, le compteur ne redescendait plus,
 * et l'adresse franchissait le plafond puis y restait <b>definitivement</b> — a
 * cause d'un incident Redis d'une seconde.
 *
 * <p>Une expiration manquante est desormais reposee, et une expiration valide
 * est laissee telle quelle : la reposer a chaque requete ferait glisser la
 * fenetre et rendrait le plafond inatteignable pour un attaquant regulier.
 */
@DisplayName("RedisRateLimitWebFilter - limitation de debit")
class RedisRateLimitWebFilterTest {

    private static final String IP = "203.0.113.7";

    private ReactiveRedisTemplate<String, String> redis;
    private ReactiveValueOperations<String, String> valeurs;
    private LocalRateLimiter repliLocal;
    private SecurityViolationRecorder enregistreur;
    private ClientIpResolver resolveur;
    private RedisRateLimitWebFilter filtre;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redis = Mockito.mock(ReactiveRedisTemplate.class);
        valeurs = Mockito.mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(valeurs);
        when(redis.expire(anyString(), any())).thenReturn(Mono.just(true));
        when(redis.getExpire(anyString())).thenReturn(Mono.just(Duration.ofSeconds(30)));

        resolveur = Mockito.mock(ClientIpResolver.class);
        when(resolveur.resolve(any())).thenReturn(IP);

        repliLocal = Mockito.mock(LocalRateLimiter.class);
        enregistreur = Mockito.mock(SecurityViolationRecorder.class);
        when(enregistreur.enregistrer(anyString(), anyString())).thenReturn(Mono.empty());

        filtre = new RedisRateLimitWebFilter(redis, resolveur, repliLocal)
                .avecEnregistreur(enregistreur);
    }

    private void compteur(long valeur) {
        when(valeurs.increment(anyString())).thenReturn(Mono.just(valeur));
    }

    /**
     * Rend l'echange apres passage dans le filtre, en POST.
     *
     * <h3>Pourquoi POST et non GET</h3>
     *
     * Le plafond anonyme de 5/min existe contre le bourrage de mots de passe et
     * de codes, et toutes ces surfaces sont des POST. Depuis que
     * {@code determineLimit} exempte les GET, un test qui interrogeait en GET
     * mesurait le plafond des LECTURES — donc 100 — en croyant mesurer celui de
     * l'authentification.
     *
     * <p>Les tests qui portent sur l'exemption des lectures utilisent
     * {@link #appelEnLecture(String)}, explicitement nomme.
     */
    private MockServerWebExchange appel(String chemin) {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.post(chemin).build());
        AtomicBoolean atteinte = new AtomicBoolean(false);
        echange.getAttributes().put("atteinte", atteinte);

        filtre.filter(echange, suite -> {
            atteinte.set(true);
            return Mono.empty();
        }).block();

        return echange;
    }

    /** Le meme appel, en GET : une LECTURE. */
    private MockServerWebExchange appelEnLecture(String chemin) {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.get(chemin).build());
        AtomicBoolean atteinte = new AtomicBoolean(false);
        echange.getAttributes().put("atteinte", atteinte);
        filtre.filter(echange, suite -> {
            atteinte.set(true);
            return Mono.empty();
        }).block();
        return echange;
    }

    /** Un appel avec une origine, comme un navigateur. */
    private MockServerWebExchange appelDepuisUnNavigateur(String chemin, String origine) {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.post(chemin).header("Origin", origine).build());
        filtre.filter(echange, suite -> Mono.empty()).block();
        return echange;
    }

    private boolean passe(MockServerWebExchange echange) {
        return ((AtomicBoolean) echange.getAttributes().get("atteinte")).get();
    }

    // ==================================================================
    @Nested
    @DisplayName("Exemption loopback : bascule de config, DÉSACTIVÉE par défaut")
    class ExemptionLoopback {

        /** Un appel POST dont le PAIR TCP est loopback, à travers le filtre donné. */
        private MockServerWebExchange appelLoopback(RedisRateLimitWebFilter f, String chemin) {
            MockServerWebExchange echange = MockServerWebExchange.from(
                    MockServerHttpRequest.post(chemin)
                            .remoteAddress(new InetSocketAddress("127.0.0.1", 54321))
                            .build());
            AtomicBoolean atteinte = new AtomicBoolean(false);
            echange.getAttributes().put("atteinte", atteinte);
            f.filter(echange, suite -> {
                atteinte.set(true);
                return Mono.empty();
            }).block();
            return echange;
        }

        @Test
        @DisplayName("exemption DÉSACTIVÉE (défaut / production) : le loopback est PLAFONNÉ")
        void desactiveeParDefautLeLoopbackEstPlafonne() {
            // 'filtre' (du setUp) n'a PAS de ParametresDeDebit : exempt-loopback
            // vaut donc false, comme en production ou la bascule n'est pas posee.
            //
            // C'EST LE GARDE-FOU DE LA FAILLE. Un reverse-proxy co-localise relaie
            // vers la passerelle en 127.0.0.1 : le pair TCP est loopback pour TOUT
            // le trafic de production. Si le loopback etait exempte sans condition
            // (ancien comportement), le plafond tombait pour le monde entier et la
            // force brute de connexion redevenait illimitee.
            compteur(6L);

            var echange = appelLoopback(filtre, "/api/v1/auth-sdk/login");

            assertThat(passe(echange))
                    .withFailMessage("""
                            Le loopback a ete exempte alors que la bascule \
                            exempt-loopback est a false (defaut/production). Derriere \
                            un reverse-proxy co-localise (127.0.0.1), tout le trafic \
                            serait alors exempte et le plafond anti-force-brute \
                            desactive pour tout le monde.""")
                    .isFalse();
            assertThat(echange.getResponse().getStatusCode())
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        }

        @Test
        @DisplayName("exemption ACTIVÉE (dev) : le loopback est exempté, meme au-dela du plafond")
        void activeeLeLoopbackEstExempte() {
            // En developpement la bascule est a true : navigateur et passerelle
            // partagent l'hote, et la rafale de chargement du tableau de bord admin
            // depasserait sinon le plafond. Le compteur est pose AU-DELA du plafond
            // pour prouver que l'exemption court-circuite AVANT tout comptage.
            RedisRateLimitWebFilter avecExemption =
                    new RedisRateLimitWebFilter(redis, resolveur, repliLocal)
                            .avecParametres(new ParametresDeDebit(5, 50, 100, 60, true));
            compteur(999L);

            var echange = appelLoopback(avecExemption, "/api/v1/auth-sdk/login");

            assertThat(passe(echange)).isTrue();
            assertThat(echange.getResponse().getStatusCode()).isNull();
            // Exempte = aucun passage par Redis.
            verify(valeurs, never()).increment(anyString());
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Decision")
    class Decision {

        @Test
        @DisplayName("sous le plafond, la requete passe avec les en-tetes de quota")
        void sousLePlafond() {
            compteur(2L);

            var echange = appel("/api/v1/auth/login");

            assertThat(passe(echange)).isTrue();
            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .isEqualTo("5");
            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Remaining"))
                    .isEqualTo("3");
        }

        @Test
        @DisplayName("au-dela du plafond, la requete est refusee en 429")
        void auDelaDuPlafond() {
            compteur(6L);

            var echange = appel("/api/v1/auth/login");

            assertThat(passe(echange)).isFalse();
            assertThat(echange.getResponse().getStatusCode())
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        }

        @Test
        @DisplayName("un depassement est SIGNALE pour alimenter la liste noire")
        void depassementSignale() {
            // Sans ce signalement, un attaquant pouvait depasser le plafond
            // indefiniment : chaque requete etait refusee isolement, mais rien
            // ne s'accumulait et l'adresse n'etait jamais mise en liste noire.
            compteur(6L);

            appel("/api/v1/auth/login");

            verify(enregistreur).enregistrer(Mockito.eq(IP), anyString());
        }

        @ParameterizedTest(name = "{0} -> plafond {1}")
        @CsvSource({
                "/api/v1/auth/login, 5",
                "/api/v1/auth/register, 5",
                // LA SURFACE SDK D'AUTH-SERVICE, qui manquait.
                //
                // "/api/v1/auth/" ne prefixe PAS "/api/v1/auth-sdk/..." : la
                // barre oblique finale ferme le motif sur le segment « auth ».
                // Toute la surface SDK — connexion, inscription, OTP,
                // reinitialisation — tombait donc dans le plafond le plus LAXE,
                // 100/min au lieu de 5/min, alors qu'elle vient d'etre rendue
                // publique.
                "/api/v1/auth-sdk/login, 5",
                "/api/v1/auth-sdk/phone/register-request, 5",
                "/api/v1/auth-sdk/forgot-password, 5",
                "/api/v1/auth-sdk/admin/login, 5",
                "/api/v1/auth-sdk/biometric/authenticate/initiate, 5",
                // Flot machine client_credentials : POST /oauth2/token
                // s'authentifie par secret en clair, en anonyme. Cible de
                // bourrage de secret au meme titre que login -> plafond strict.
                "/api/v1/oauth2/token, 5",
                "/api/v1/admin/accounts/x, 50",
                "/actuator/health, 50",
                "/api/v1/users/me, 100"
        })
        @DisplayName("le plafond depend de la famille de chemins")
        void plafondParFamille(String chemin, int plafondAttendu) {
            // L'espace d'authentification anonyme est le plus expose : essai de
            // mots de passe, epuisement des codes SMS qui coutent de l'argent.
            //
            // Et c'est le seul rempart contre la force brute DISTRIBUEE : le
            // verrouillage de compte se contourne en changeant d'identifiant a
            // chaque essai, la limitation par IP non.
            compteur(1L);

            var echange = appel(chemin);

            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .isEqualTo(String.valueOf(plafondAttendu));
        }

        @Test
        @DisplayName("un chemin percent-encode est classe comme sa forme decodee (anti-contournement)")
        void encodageNeContournePasLePlafond() {
            // /api/v1/oauth%32/token : %32 == '2'. Le routeur en aval matche des
            // SEGMENTS DECODES (PathPattern) et route donc vers /oauth2/token.
            // Si la classification lisait le chemin BRUT, startsWith(
            // "/api/v1/oauth2/") serait FAUX et la requete tomberait dans le
            // plafond laxe (100) : un attaquant contournait le plafond de
            // bourrage en encodant un caractere du prefixe. On exige le plafond
            // strict (5). L'URI est construite directement pour que %32 ne soit
            // pas re-encode par l'expansion d'un gabarit.
            compteur(1L);

            var echange = MockServerWebExchange.from(MockServerHttpRequest
                    .method(HttpMethod.POST, java.net.URI.create("/api/v1/oauth%32/token"))
                    .build());
            filtre.filter(echange, suite -> Mono.empty()).block();

            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .isEqualTo("5");
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Une LECTURE n'est pas soumise au plafond anonyme")
    class LecturesExemptees {

        /**
         * LE DEFAUT QUE CES TESTS FERMENT.
         *
         * <p>{@code PUBLIC_AUTH_LIMIT} vaut 5 par minute, et c'est la bonne
         * valeur pour {@code /login}, {@code /register} et les OTP. Mais il
         * frappait tout {@code /api/v1/auth-sdk/**}, GET compris.
         *
         * <p>Mesure sur le service en marche : ouvrir l'espace personnel
         * consomme deux appels d'authentification, et l'onglet Securite cinq —
         * donc cet onglet epuisait le plafond a lui seul et se brisait, en
         * affichant « Connexion impossible. Verifiez votre reseau. »
         *
         * <p>Et le compteur est par ADRESSE IP. Derriere un partage d'adresse —
         * un bureau, un cybercafe, le NAT d'un operateur mobile, ce qui est la
         * norme au Mali — cinq personnes qui consultent leur compte dans la
         * meme minute bloquaient la sixieme.
         */
        @ParameterizedTest(name = "GET {0}")
        @ValueSource(strings = {
                "/api/v1/auth-sdk/profile",
                "/api/v1/auth-sdk/sessions",
                "/api/v1/auth-sdk/alerts/new-login",
                "/api/v1/auth-sdk/trusted-devices",
                "/api/v1/auth-sdk/backup-codes/state",
                "/api/v1/auth-sdk/oauth2/accounts",
        })
        @DisplayName("une lecture de son propre compte echappe au plafond anonyme")
        void lectureExemptee(String chemin) {
            compteur(1L);

            var echange = appelEnLecture(chemin);

            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .withFailMessage("""
                            %s est plafonne a 5 appels par minute.

                            C'est le plafond pense contre le bourrage de mots de \
                            passe. Applique a une LECTURE de son propre compte, il \
                            casse l'onglet Securite — qui fait cinq lectures a lui \
                            seul — et bloque la sixieme personne derriere un meme \
                            NAT.""", chemin)
                    .isNotEqualTo("5");
        }

        /**
         * L'exemption ne doit PAS toucher les ecritures.
         *
         * <p>C'est l'autre moitie de la regle, et la plus importante : si un
         * POST de connexion passait a 100/min, le plafond ne limiterait plus
         * rien la ou il sert. Le test precedent, pris seul, serait satisfait
         * par un filtre qui exempte tout.
         */
        @ParameterizedTest(name = "POST {0}")
        @ValueSource(strings = {
                "/api/v1/auth-sdk/login",
                "/api/v1/auth-sdk/phone/register-request",
                "/api/v1/auth-sdk/forgot-password",
                "/api/v1/auth-sdk/password/change",
                "/api/v1/auth-sdk/totp/confirm",
                "/api/v1/auth-sdk/trusted-devices",
        })
        @DisplayName("une ECRITURE garde le plafond anonyme, meme authentifiee")
        void ecritureNonExemptee(String chemin) {
            compteur(1L);

            var echange = appel(chemin);

            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .withFailMessage("""
                            %s n'est plus plafonne a 5 appels par minute.

                            Toutes les surfaces qui portent un secret — mot de \
                            passe, code OTP, code TOTP — sont des ecritures. Les \
                            exempter rendrait le plafond inutile la ou il \
                            existe.""", chemin)
                    .isEqualTo("5");
        }

        /**
         * LE PREAMBULE CORS, ET LA REGRESSION QUE J'AI INTRODUITE.
         *
         * <p>Une premiere version de l'exemption ne couvrait que GET. Or tout
         * appel authentifie depuis un navigateur est PRECEDE d'un preambule en
         * OPTIONS : le budget de 5/min se consommait donc deux fois plus vite
         * qu'avant le correctif, et le depassement nourrissait la liste noire
         * d'adresses.
         *
         * <p>Mesure sur le service en marche, huit preambules d'affilee :
         *
         * <pre>200 200 200 200 200 429 403 403</pre>
         *
         * <p>Les trois derniers etaient refuses par la liste noire, pour avoir
         * demande l'autorisation de faire une lecture.
         *
         * <p>Un preambule ne porte ni corps ni identifiants. Il ne peut pas
         * etre une tentative de force brute.
         */
        @Test
        @DisplayName("un preambule CORS echappe au plafond anonyme")
        void preambuleExempte() {
            compteur(1L);

            MockServerWebExchange echange = MockServerWebExchange.from(
                    MockServerHttpRequest.options("/api/v1/auth-sdk/profile")
                            .header("Origin", "http://localhost:5173")
                            .header("Access-Control-Request-Method", "GET")
                            .build());
            filtre.filter(echange, suite -> Mono.empty()).block();

            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .withFailMessage("""
                            Un preambule CORS est plafonne a 5 appels par minute.

                            Tout appel authentifie depuis un navigateur en declenche \
                            un : le budget se consomme deux fois plus vite, et le \
                            depassement met l'adresse en liste noire. Un preambule \
                            ne porte ni corps ni identifiants.""")
                    .isNotEqualTo("5");
        }

        @Test
        @DisplayName("une methode inconnue est traitee comme sensible")
        void methodeInconnueEstSensible() {
            // Le sens PRUDENT : un verbe qu'on ne reconnait pas ne doit pas
            // gagner le plafond le plus laxe par defaut.
            compteur(1L);

            MockServerWebExchange echange = MockServerWebExchange.from(
                    MockServerHttpRequest.method(HttpMethod.PATCH, "/api/v1/auth-sdk/profile")
                            .build());
            filtre.filter(echange, suite -> Mono.empty()).block();

            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .isEqualTo("5");
        }

        /**
         * Le MEME chemin, deux verbes, deux plafonds.
         *
         * <p>{@code /trusted-devices} se lit en GET et s'accorde en POST — avec
         * un code TOTP. C'est le cas qui prouve que la regle porte sur le verbe
         * et non sur le chemin.
         */
        @Test
        @DisplayName("un meme chemin recoit deux plafonds selon le verbe")
        void memeCheminDeuxVerbes() {
            compteur(1L);
            String enLecture = appelEnLecture("/api/v1/auth-sdk/trusted-devices")
                    .getResponse().getHeaders().getFirst("X-Rate-Limit-Limit");

            compteur(1L);
            String enEcriture = appel("/api/v1/auth-sdk/trusted-devices")
                    .getResponse().getHeaders().getFirst("X-Rate-Limit-Limit");

            assertThat(enLecture).isNotEqualTo(enEcriture);
            assertThat(enEcriture).isEqualTo("5");
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le refus est LISIBLE par un navigateur")
    class RefusLisible {

        private static final String ORIGINE = "http://localhost:5173";

        private void avecCorsConfigure() {
            CorsConfiguration configuration = new CorsConfiguration();
            configuration.addAllowedOrigin(ORIGINE);
            configuration.setAllowCredentials(true);
            configuration.setExposedHeaders(java.util.List.of("Retry-After"));
            filtre.avecCors(echange -> configuration);
        }

        /**
         * LE DEFAUT QUE CE TEST FERME.
         *
         * <p>Ce filtre est pose a {@code SecurityWebFiltersOrder.FIRST}, donc
         * AVANT la chaine CORS. Quand il court-circuite, la reponse partait sans
         * {@code Access-Control-Allow-Origin} : le navigateur la bloquait,
         * {@code fetch} levait un {@code TypeError}, et l'ecran affichait
         * « Connexion impossible. Verifiez votre reseau. »
         *
         * <p>Mesure sur le service en marche : un 200 portait les en-tetes, le
         * 429 non — alors que {@code Access-Control-Expose-Headers} liste deja
         * {@code Retry-After}. Le message « reessayez dans 60 secondes » etait
         * ecrit, traduit en trois langues, et ne pouvait JAMAIS s'afficher.
         */
        @Test
        @DisplayName("un 429 porte les en-tetes CORS de l'origine autorisee")
        void refusAvecCors() {
            avecCorsConfigure();
            compteur(99L);

            var echange = appelDepuisUnNavigateur("/api/v1/auth-sdk/login", ORIGINE);

            assertThat(echange.getResponse().getStatusCode())
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(echange.getResponse().getHeaders().getAccessControlAllowOrigin())
                    .withFailMessage("""
                            Le 429 ne porte pas Access-Control-Allow-Origin.

                            Un navigateur bloque la reponse avant que le code la \
                            voie : l'application affiche une panne de reseau au \
                            lieu d'un plafond, et la personne reessaie tout de \
                            suite.""")
                    .isEqualTo(ORIGINE);
        }

        /**
         * {@code Expose-Headers} est indispensable, et distinct de
         * {@code Allow-Origin}.
         *
         * <p>Sans lui, le navigateur livre la reponse mais CACHE
         * {@code Retry-After} : le code sait qu'il est plafonne, sans savoir
         * pour combien de temps. Le message afficherait « trop de tentatives »
         * sans delai — donc sans ce qu'on vient chercher.
         */
        @Test
        @DisplayName("Retry-After est expose, et pas seulement envoye")
        void retryAfterExpose() {
            avecCorsConfigure();
            compteur(99L);

            var echange = appelDepuisUnNavigateur("/api/v1/auth-sdk/login", ORIGINE);

            assertThat(echange.getResponse().getHeaders().getFirst("Retry-After")).isNotNull();
            assertThat(echange.getResponse().getHeaders().getAccessControlExposeHeaders())
                    .withFailMessage("""
                            Retry-After est envoye mais pas EXPOSE : le navigateur \
                            le cache au code, qui saura qu'il est plafonne sans \
                            savoir pour combien de temps.""")
                    .contains("Retry-After");
        }

        /**
         * Une origine NON autorisee ne recoit rien.
         *
         * <p>Le refus reste un refus. Echo inconditionnel de l'en-tete
         * {@code Origin} serait une autorisation universelle, donc exactement
         * l'inverse de ce que CORS protege.
         */
        @Test
        @DisplayName("une origine non autorisee ne recoit aucun en-tete CORS")
        void origineNonAutorisee() {
            avecCorsConfigure();
            compteur(99L);

            var echange = appelDepuisUnNavigateur(
                    "/api/v1/auth-sdk/login", "https://site-de-quelquun-dautre.invalid");

            assertThat(echange.getResponse().getStatusCode())
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(echange.getResponse().getHeaders().getAccessControlAllowOrigin())
                    .withFailMessage("""
                            Une origine non autorisee a recu \
                            Access-Control-Allow-Origin. Un echo inconditionnel de \
                            l'en-tete Origin est une autorisation universelle.""")
                    .isNull();
        }

        /**
         * Sans configuration CORS, le filtre doit continuer de refuser.
         *
         * <p>Le champ est facultatif — les constructeurs existants sont
         * conserves pour les tests — et un plafond qui leverait faute de
         * configuration CORS laisserait passer la requete suivante.
         */
        @Test
        @DisplayName("sans configuration CORS, le refus reste un refus")
        void sansCorsLeRefusTient() {
            compteur(99L);

            var echange = appelDepuisUnNavigateur("/api/v1/auth-sdk/login", ORIGINE);

            assertThat(echange.getResponse().getStatusCode())
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(echange.getResponse().getHeaders().getAccessControlAllowOrigin()).isNull();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("La forme du prefixe de chemin")
    class FormeDuPrefixe {

        /**
         * Le defaut que ce test existe pour empecher.
         *
         * <p>Le commentaire de {@code determineLimit} annoncait « tout l'espace
         * d'authentification anonyme », et le motif n'en couvrait que la moitie :
         * {@code "/api/v1/auth/"} ne prefixe pas {@code "/api/v1/auth-sdk/"}.
         *
         * <p>C'est la meme famille de defaut que les trois deja corriges dans
         * les filtres de ce service — un controle de chemin qui designe moins
         * large, ou plus large, que son intention. Ici il designait moins, et le
         * cout etait un plafond vingt fois trop permissif sur la surface la plus
         * exposee.
         */
        @Test
        @DisplayName("auth-sdk et auth recoivent le MEME plafond")
        void authSdkEtAuthMemePlafond() {
            compteur(1L);
            String plafondAuth = appel("/api/v1/auth/login").getResponse()
                    .getHeaders().getFirst("X-Rate-Limit-Limit");

            compteur(1L);
            String plafondSdk = appel("/api/v1/auth-sdk/login").getResponse()
                    .getHeaders().getFirst("X-Rate-Limit-Limit");

            assertThat(plafondSdk)
                    .withFailMessage("la surface SDK d'auth-service recoit un plafond "
                            + "different de celle d'interface-service, alors que les deux "
                            + "sont des endpoints d'authentification publics")
                    .isEqualTo(plafondAuth);
        }

        @Test
        @DisplayName("un chemin voisin ne beneficie pas du plafond sensible par hasard")
        void unCheminVoisinNEstPasConfondu() {
            // L'inverse du defaut : le motif ne doit pas non plus ouvrir le
            // plafond strict a des chemins qui n'en relevent pas. /auth-users/**
            // est une surface d'administration, pas d'authentification.
            compteur(1L);

            var echange = appel("/api/v1/auth-users/x/roles/ADMIN");

            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .isNotEqualTo("5");
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Expiration de la cle de comptage")
    class Expiration {

        @Test
        @DisplayName("l'expiration est posee a la premiere requete")
        void posseePremiereRequete() {
            compteur(1L);

            appel("/api/v1/auth/login");

            verify(redis).expire(anyString(), any());
        }

        @Test
        @DisplayName("une expiration MANQUANTE est reposee")
        void expirationReparee() {
            // LE defaut corrige. Sans cette reparation, une cle orpheline — issue
            // d'un expire ayant echoue au premier appel — ne redescendait jamais,
            // et l'adresse restait limitee definitivement.
            compteur(3L);
            when(redis.getExpire(anyString())).thenReturn(Mono.just(Duration.ofSeconds(-1)));

            appel("/api/v1/auth/login");

            verify(redis).expire(anyString(), any());
        }

        @Test
        @DisplayName("une expiration VALIDE n'est pas reposee")
        void expirationConservee() {
            // La reposer a chaque requete ferait glisser la fenetre : un
            // attaquant envoyant une requete toutes les cinquante secondes
            // n'atteindrait jamais le plafond.
            compteur(3L);

            appel("/api/v1/auth/login");

            verify(redis, never()).expire(anyString(), any());
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Panne de Redis - repli local")
    class Repli {

        @Test
        @DisplayName("Redis injoignable bascule sur le compteur local")
        void repliSurCompteurLocal() {
            // Contrairement a la liste noire, la limitation ne s'ouvre pas en cas
            // de panne : un plafond en memoire prend le relais. Laisser passer
            // sans limite exposerait l'essai de mots de passe au moment ou la
            // supervision est deja degradee.
            when(valeurs.increment(anyString()))
                    .thenReturn(Mono.error(new RuntimeException("Redis injoignable")));
            when(repliLocal.tryConsume(anyString(), Mockito.anyInt())).thenReturn(true);

            var echange = appel("/api/v1/auth/login");

            assertThat(passe(echange)).isTrue();
            verify(repliLocal).tryConsume(anyString(), Mockito.anyInt());
        }

        @Test
        @DisplayName("le plafond local epuise refuse aussi en 429")
        void plafondLocalEpuise() {
            when(valeurs.increment(anyString()))
                    .thenReturn(Mono.error(new RuntimeException("Redis injoignable")));
            when(repliLocal.tryConsume(anyString(), Mockito.anyInt())).thenReturn(false);

            var echange = appel("/api/v1/auth/login");

            assertThat(passe(echange)).isFalse();
            assertThat(echange.getResponse().getStatusCode())
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        }

        @Test
        @DisplayName("une reponse vide de Redis ne perd pas la requete")
        void reponseVideNePerdPasLaRequete() {
            // Meme piege que celui trouve dans IpBlacklistWebFilter : un Mono
            // vide traverse les flatMap sans les declencher, et la requete
            // n'est ni transmise ni repondue — un client en attente jusqu'a son
            // delai d'expiration. onErrorResume ne s'applique pas : il n'y a
            // pas d'erreur, juste une absence de valeur.
            when(valeurs.increment(anyString())).thenReturn(Mono.empty());
            when(repliLocal.tryConsume(anyString(), Mockito.anyInt())).thenReturn(true);

            var echange = appel("/api/v1/auth/login");

            assertThat(passe(echange))
                    .withFailMessage("une reponse vide de Redis perd la requete : "
                            + "ni suite de chaine, ni reponse, donc un client en "
                            + "attente jusqu'a son delai d'expiration")
                    .isTrue();

            // Et le repli local DOIT avoir ete consulte : laisser passer sans
            // plafond exposerait l'essai de mots de passe au moment precis ou la
            // supervision est degradee.
            verify(repliLocal).tryConsume(anyString(), Mockito.anyInt());
        }
    }

    /** POST avec un jeton Bearer, comme un appel authentifie depuis le navigateur. */
    private MockServerWebExchange appelAvecJeton(String chemin) {
        MockServerWebExchange echange = MockServerWebExchange.from(
                MockServerHttpRequest.post(chemin)
                        .header("Authorization", "Bearer jeton.de.test").build());
        AtomicBoolean atteinte = new AtomicBoolean(false);
        echange.getAttributes().put("atteinte", atteinte);
        filtre.filter(echange, suite -> {
            atteinte.set(true);
            return Mono.empty();
        }).block();
        return echange;
    }

    @Nested
    @DisplayName("Une gestion AUTHENTIFIEE sans secret sort du plafond anonyme")
    class GestionAuthentifiee {

        @ParameterizedTest(name = "POST {0} + Bearer -> 100/min")
        @ValueSource(strings = {
                "/api/v1/auth-sdk/totp/enroll",
                "/api/v1/auth-sdk/2fa/sms/enable",
                "/api/v1/auth-sdk/2fa/email/enable",
                "/api/v1/auth-sdk/sessions",
                "/api/v1/auth-sdk/logout",
                "/api/v1/auth-sdk/alerts/new-login",
        })
        @DisplayName("avec un Bearer, une action sans secret passe au plafond protege")
        void elevee(String chemin) {
            compteur(1L);
            var echange = appelAvecJeton(chemin);
            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .withFailMessage("%s authentifie sans secret devrait etre a 100/min", chemin)
                    .isEqualTo("100");
        }

        /**
         * LE CŒUR DE LA REGLE : un Bearer ne doit JAMAIS relever une surface
         * anonyme (un faux jeton y suffirait) ni une ecriture qui VERIFIE un
         * secret (un jeton vole brute-forcerait le mot de passe ou un code).
         */
        @ParameterizedTest(name = "POST {0} + Bearer -> reste 5/min")
        @ValueSource(strings = {
                "/api/v1/auth-sdk/login",
                "/api/v1/auth-sdk/phone/register-request",
                "/api/v1/auth-sdk/password/change",
                "/api/v1/auth-sdk/totp/confirm",
                "/api/v1/auth-sdk/backup-codes",
                "/api/v1/auth-sdk/2fa/sms/disable",
                "/api/v1/auth-sdk/phone/confirm-verify",
                "/api/v1/auth-sdk/trusted-devices",
        })
        @DisplayName("un Bearer ne releve ni une surface anonyme ni une verification de secret")
        void nonElevee(String chemin) {
            compteur(1L);
            var echange = appelAvecJeton(chemin);
            assertThat(echange.getResponse().getHeaders().getFirst("X-Rate-Limit-Limit"))
                    .withFailMessage("%s ne doit pas depasser 5/min meme avec un Bearer", chemin)
                    .isEqualTo("5");
        }
    }
}
