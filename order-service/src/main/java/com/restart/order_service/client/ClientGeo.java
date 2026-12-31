package com.restart.order_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.exception.RefusExplique;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Le frais de livraison, calcule par geo-service au moment ou order-service le
 * FACTURE sur la commande.
 *
 * <h2>Pourquoi ce client a un cache, alors que les autres n'en ont pas</h2>
 *
 * {@link ClientMarketStock} s'interdit tout cache : un stock en cache est un
 * stock faux, et le faux s'y paie en articles vendus deux fois. Le frais de
 * livraison est different : il depend d'une zone et d'un bareme qui changent
 * rarement, et pour une destination donnee il est STABLE d'un achat a l'autre.
 *
 * <p>Le cache ici n'est PAS une optimisation du chemin heureux — geo repond en
 * quelques millisecondes. Il sert UNIQUEMENT de repli quand geo est en panne :
 * on sert la derniere valeur connue pour cette destination plutot que de
 * refuser la vente. Tant que geo repond, on l'interroge a chaque fois (un
 * administrateur peut avoir change le bareme), et on rafraichit le cache.
 *
 * <h2>LE FRAIS NE DEVIENT JAMAIS ZERO, c'est la regle centrale</h2>
 *
 * Une panne de plusieurs jours qui ferait passer toutes les livraisons a zero
 * couterait tres cher. Donc, sur une ecriture qui engage de l'argent, on ne
 * degrade pas en silence (meme principe que {@link ClientProfilUtilisateur},
 * qui refuse de creer une commande sans pays plutot que d'en inventer un) :
 *
 * <ul>
 *   <li>geo repond : on facture le frais calcule. Hors zone -> l'appelant
 *       REFUSE la commande (ni commande, ni paiement hors de la couverture) ;</li>
 *   <li>geo en panne, mais cette destination a deja ete calculee recemment :
 *       on sert le cache de repli ;</li>
 *   <li>geo en panne et rien en cache : on REFUSE proprement
 *       ({@link OrderException#dependanceIndisponible}), « reessayez ». Jamais
 *       zero.</li>
 * </ul>
 *
 * <h2>Le delai est a l'INTERIEUR, le disjoncteur a l'exterieur</h2>
 *
 * Meme ordre que partout ailleurs dans ce depot : sans delai, le disjoncteur
 * n'aurait aucun echec a compter ; pose a l'interieur, il ne verrait jamais une
 * dependance figee.
 */
@Component
public class ClientGeo {

    private static final Logger log = LoggerFactory.getLogger(ClientGeo.class);

    static final String DISJONCTEUR = "geo-service-livraison";
    // Disjoncteur DISTINCT de celui du prix : la recherche d'adresse est
    // declenchable par l'acheteur avec un identifiant quelconque (404 a
    // volonte). Partager le disjoncteur laisserait ces 404 ouvrir le circuit du
    // CALCUL DE PRIX et refuser toutes les commandes (deni de service).
    static final String DISJONCTEUR_ADRESSE = "geo-service-adresse";
    static final String CHEMIN = "/internal/geo/livraison";
    static final String CHEMIN_ADRESSE = "/internal/geo/adresses/{id}";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;
    private final Duration repli;
    private final int tailleMax;

    /** Cache de repli, borne. Per-instance : il n'a pas a etre partage, chaque
     * instance reconstruit le sien au fil des achats, et une valeur fausse ne
     * sortirait de toute facon jamais (on n'ecrit que des reponses reelles). */
    private final Map<String, Entree> cache = new ConcurrentHashMap<>();

    public ClientGeo(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${geo-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${geo-service.timeout-seconds:3}") long delaiEnSecondes,
            @Value("${geo-service.cache-repli-heures:24}") long repliEnHeures,
            @Value("${geo-service.cache-taille-max:5000}") int tailleMax) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
        this.repli = Duration.ofHours(repliEnHeures);
        this.tailleMax = tailleMax;

        disjoncteur.declarer(DISJONCTEUR);
        disjoncteur.declarer(DISJONCTEUR_ADRESSE);

        if (this.urlDuService.isBlank()) {
            log.error("geo-service.url n'est pas configure : AUCUN frais de livraison "
                    + "ne pourra etre calcule, donc AUCUNE COMMANDE ne pourra etre creee. "
                    + "Renseigner GEO_SERVICE_URL.");
        }
    }

    /**
     * Resout le frais pour une destination.
     *
     * @param paysCode   pays de DESTINATION (ISO alpha-2), fige sur la commande
     * @param lat        latitude de destination
     * @param lng        longitude de destination
     * @param origineLat latitude de la boutique (origine), ou {@code null} :
     *                   sans origine, geo retombe sur le forfait, jamais zero
     * @param origineLng longitude de la boutique
     */
    public Mono<Frais> frais(String paysCode, double lat, double lng,
                             Double origineLat, Double origineLng) {
        if (urlDuService.isBlank()) {
            // Mauvaise configuration : on refuse plutot que de facturer zero.
            return Mono.error(OrderException.dependanceIndisponible("geo-service"));
        }

        String uri = UriComponentsBuilder.fromUriString(urlDuService + CHEMIN)
                .queryParam("paysCode", paysCode)
                .queryParam("lat", lat)
                .queryParam("lng", lng)
                .queryParamIfPresent("origineLat", java.util.Optional.ofNullable(origineLat))
                .queryParamIfPresent("origineLng", java.util.Optional.ofNullable(origineLng))
                .toUriString();

        String cle = cle(paysCode, lat, lng, origineLat, origineLng);

        Mono<Frais> appel = webClient.get()
                .uri(uri)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(ReponseGeo.class)
                .map(ClientGeo::versFrais);

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                // Chaque reponse reelle alimente le repli : seule une valeur
                // calculee par geo entre dans le cache.
                .doOnNext(f -> poser(cle, f))
                .onErrorResume(erreur -> {
                    Frais deRepli = depuisLeRepli(cle);
                    if (deRepli != null) {
                        log.warn("geo-service indisponible ({}) : frais servi du cache de "
                                        + "repli pour cette destination",
                                erreur.getClass().getSimpleName());
                        return Mono.just(deRepli);
                    }
                    // Rien en cache : on REFUSE. Jamais zero sur le chemin de
                    // l'argent.
                    log.warn("geo-service indisponible ({}) et aucun frais en cache pour "
                            + "cette destination : la commande sera refusee",
                            erreur.getClass().getSimpleName());
                    return Mono.error(OrderException.dependanceIndisponible("geo-service"));
                });
    }

    /**
     * L'adresse du carnet de l'acheteur, comme SOURCE DE VÉRITÉ du point tarifé
     * (sécurité : on ne tarife pas sur des coordonnées librement posées dans le
     * corps du passage en caisse). Repli SOUPLE : si geo est indisponible ou si
     * l'adresse est <b>introuvable / non possédée</b> (4xx), c'est une mauvaise
     * DEMANDE : on la traduit en refus que l'appelant PROPAGE (jamais de repli
     * silencieux sur un point librement posé, sinon le contrôle anti-fraude se
     * contourne en nommant une adresse bidon). Seule une PANNE (réseau, 5xx,
     * délai, disjoncteur ouvert) rend un {@code Mono.empty()} : l'appelant
     * retombe alors sur les coordonnées du corps — la disponibilité n'est jamais
     * pire qu'aujourd'hui, et une panne de geo dégrade de toute façon aussi le
     * prix (servi du cache ou refusé).
     */
    public Mono<AdresseAutorite> adresse(String id, String authUserId) {
        if (urlDuService.isBlank() || id == null || id.isBlank()
                || authUserId == null || authUserId.isBlank()) {
            return Mono.empty();
        }
        String uri = UriComponentsBuilder.fromUriString(urlDuService + CHEMIN_ADRESSE)
                .queryParam("authUserId", authUserId)
                .encode()
                .buildAndExpand(id)
                .toUriString();

        Mono<AdresseAutorite> appel = webClient.get()
                .uri(uri)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                // Un 4xx (404 : adresse inexistante ou hors carnet de l'acheteur)
                // est traduit AVANT le disjoncteur : c'est un refus de demande,
                // pas une panne, donc il ne doit PAS compter comme un échec.
                .onStatus(HttpStatusCode::is4xxClientError,
                        reponse -> Mono.error(RefusExplique.demandeInvalide(
                                "Adresse de livraison introuvable ou hors de votre carnet")))
                .bodyToMono(AdresseAutorite.class);

        return disjoncteur.proteger(DISJONCTEUR_ADRESSE, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    // SEUL un refus de demande (4xx) se propage : on NE retombe
                    // PAS sur le corps, l'appelant refuse la commande. Tout le
                    // reste — panne réseau, 5xx, délai, et le 503 du DISJONCTEUR
                    // OUVERT (OrderException.dependanceIndisponible, 5xx) — suit
                    // le repli souple sur le point du corps, qui est sa raison
                    // d'être.
                    if (erreur instanceof OrderException refus
                            && refus.getStatusCode().is4xxClientError()) {
                        return Mono.error(refus);
                    }
                    log.warn("Adresse d'autorité indisponible ({}) : repli sur le point du corps",
                            erreur.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    // ------------------------------------------------------------------
    // Cache de repli, borne et date
    // ------------------------------------------------------------------

    private void poser(String cle, Frais valeur) {
        if (cache.size() >= tailleMax) {
            // Borne memoire : on purge d'abord le perime, et si cela ne suffit
            // pas (beaucoup de destinations recentes), on vide. Un cache de
            // repli vide ne fait que ramener au refus, jamais a un faux frais.
            Instant limite = Instant.now().minus(repli);
            cache.entrySet().removeIf(e -> e.getValue().pose().isBefore(limite));
            if (cache.size() >= tailleMax) {
                cache.clear();
            }
        }
        cache.put(cle, new Entree(valeur, Instant.now()));
    }

    private Frais depuisLeRepli(String cle) {
        Entree e = cache.get(cle);
        if (e == null) {
            return null;
        }
        if (e.pose().isBefore(Instant.now().minus(repli))) {
            // Trop vieux pour etre servi : un bareme a pu changer entre-temps.
            cache.remove(cle);
            return null;
        }
        return e.valeur();
    }

    /**
     * Cle de cache : la destination et l'origine arrondies a ~110 m (3
     * decimales). A cette resolution, l'ecart de distance est negligeable
     * devant le frais, et deux achats livres au meme endroit partagent la meme
     * entree.
     */
    private static String cle(String paysCode, double lat, double lng,
                              Double origineLat, Double origineLng) {
        return paysCode + '|' + arr(lat) + '|' + arr(lng) + '|'
                + (origineLat == null ? "" : arr(origineLat)) + '|'
                + (origineLng == null ? "" : arr(origineLng));
    }

    private static String arr(double v) {
        return BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP).toPlainString();
    }

    private static Frais versFrais(ReponseGeo r) {
        // XOF n'a pas de centimes : le frais est arrondi a l'entier. Un
        // BigDecimal nul (jamais attendu quand desservi) devient zero cote
        // montant, mais `desservi` reste la seule verite sur la couverture.
        long montant = r.fraisLivraison() == null ? 0L
                : r.fraisLivraison().setScale(0, RoundingMode.HALF_UP).longValueExact();
        return new Frais(r.desservi(), montant, r.devise(), r.mode(), r.distanceKm());
    }

    private record Entree(Frais valeur, Instant pose) {
    }

    /** Ce que geo-service rend (on n'en lit que ce dont on a besoin). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReponseGeo(boolean desservi, BigDecimal fraisLivraison, String devise,
                              String mode, BigDecimal distanceKm) {
    }

    /**
     * L'adresse d'autorité renvoyée par geo (point GPS + pays + niveaux admin).
     * {@code latitude}/{@code longitude} peuvent être nuls si l'acheteur n'a pas
     * posé de point sur cette adresse — l'appelant décide alors du repli.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AdresseAutorite(String paysCode, Double latitude, Double longitude,
                                  Map<String, String> niveaux) {
    }

    /**
     * Le frais resolu, tel que order-service s'en sert.
     *
     * @param desservi   {@code false} = aucune zone active ne couvre le point.
     *                   L'appelant REFUSE alors la commande.
     * @param montant    le frais, en unite entiere de la devise (XOF)
     * @param devise     la devise du frais, telle que rendue par geo
     * @param mode       FORFAIT | PAR_KM | PALIERS (tracabilite / affichage)
     * @param distanceKm distance retenue, ou {@code null} si aucune origine
     */
    public record Frais(boolean desservi, long montant, String devise, String mode,
                        BigDecimal distanceKm) {
    }
}
