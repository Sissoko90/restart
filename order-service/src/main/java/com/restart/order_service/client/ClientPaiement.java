package com.restart.order_service.client;

import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.order_service.exception.OrderException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * L'initiation d'un paiement, chez payment-service.
 *
 * <h2>Un appel SORTANT vers {@code /internal}, comme pour le stock</h2>
 *
 * Même schéma que {@link ClientMarketStock} : POST direct vers
 * {@code ${payment-service.url}/internal/payments}, en-tête {@code X-Internal-Secret}
 * partagé, protégé par un disjoncteur dédié. On ne passe PAS par la passerelle —
 * {@code /internal/**} n'y est pas routé — et payment-service applique de son
 * côté {@code AutorisationInterne} sur ce même secret.
 *
 * <h2>Le MONTANT part d'ICI, jamais du navigateur</h2>
 *
 * order-service est l'appelant de CONFIANCE : il porte le montant qu'il tient de
 * la commande qu'il a lui-même figée. payment-service refuse par construction
 * tout montant qui viendrait du client. C'est la même règle que pour la
 * réservation de stock : ce qui engage de l'argent ne se lit pas dans la requête
 * de l'acheteur.
 *
 * <h2>Rien n'est mis en cache</h2>
 *
 * Une initiation écrit (elle crée un paiement chez le fournisseur). La rejouer
 * depuis un cache créerait un second paiement.
 */
@Component
public class ClientPaiement {

    private static final Logger log = LoggerFactory.getLogger(ClientPaiement.class);

    static final String DISJONCTEUR = "payment-service";
    static final String CHEMIN_INITIER = "/internal/payments";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientPaiement(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${payment-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${payment-service.timeout-seconds:8}") long delaiEnSecondes) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);

        if (this.urlDuService.isBlank()) {
            log.error("payment-service.url n'est pas configure : AUCUN paiement ne "
                    + "pourra etre initie. Renseigner PAYMENT_SERVICE_URL.");
        }
    }

    /**
     * Initie un paiement pour une commande, et rend l'URL où rediriger l'acheteur.
     *
     * <p>N'avance PAS le statut de la commande : la commande reste {@code A_PAYER}
     * jusqu'à ce que payment-service CONSTATE l'encaissement réel et le publie
     * (consommé par {@code PaiementStatutListener}). Une URL rendue ne prouve pas
     * un paiement.
     *
     * @throws OrderException 503 si payment-service est injoignable ou refuse
     *         (aucun fournisseur actif, secrets absents, montant hors bornes…) :
     *         pour l'acheteur, l'initiation a échoué, il réessaiera
     */
    public Mono<PaiementInitie> initier(InitierPaiement demande) {
        if (urlDuService.isBlank()) {
            return Mono.error(OrderException.dependanceIndisponible("payment-service"));
        }

        Mono<PaiementInitie> appel = webClient.post()
                .uri(urlDuService + CHEMIN_INITIER)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(demande)
                // Tout 4xx/5xx de payment-service (pas de fournisseur actif,
                // montant hors bornes, secrets absents) est pour l'acheteur une
                // indisponibilité : il n'y a rien qu'il puisse corriger dans sa
                // requête. On ne distingue pas ici, et on laisse le disjoncteur
                // réagir aux pannes réelles.
                .retrieve()
                .onStatus(HttpStatusCode::isError,
                        reponse -> Mono.error(OrderException.dependanceIndisponible("payment-service")))
                .bodyToMono(PaiementInitie.class)
                .switchIfEmpty(Mono.error(() -> new IllegalStateException(
                        "payment-service a repondu sans corps a une initiation")));

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorMap(erreur -> erreur instanceof OrderException ? erreur
                        : OrderException.dependanceIndisponible("payment-service"));
    }

    // ==================================================================
    // LE CONTRAT AVEC payment-service (appel SORTANT)
    // ==================================================================
    // Déclarés ici, et non dans dto/request ou dto/response : ce ne sont ni des
    // messages reçus ni des messages rendus par ce service, mais le contrat d'un
    // appel sortant — exactement comme pour ClientMarketStock.

    /**
     * La demande d'initiation. Le {@code montant} est fixé par ce service de
     * confiance ; {@code provider} est facultatif (défaut = fournisseur par
     * défaut actif chez payment-service).
     *
     * @param commandeId    référence opaque (l'id de la commande, en chaîne)
     * @param utilisateurId propriétaire (contrôle d'accès de GET /payments/{id})
     * @param montant       montant à payer (> 0), calculé côté serveur
     * @param devise        devise de la commande (ex. XOF)
     * @param provider      fournisseur souhaité, ou nul pour le défaut
     * @param lang          langue de la page de paiement (fr/en/ar)
     */
    public record InitierPaiement(
            String commandeId,
            String utilisateurId,
            BigDecimal montant,
            String devise,
            String provider,
            String lang) {
    }

    /**
     * La réponse : l'identifiant du paiement, l'URL de redirection, le statut
     * initial.
     *
     * <p>{@code @JsonIgnoreProperties} : payment-service peut enrichir sa réponse
     * sans casser ce client.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaiementInitie(
            String paymentId,
            String paymentUrl,
            String statut) {
    }
}
