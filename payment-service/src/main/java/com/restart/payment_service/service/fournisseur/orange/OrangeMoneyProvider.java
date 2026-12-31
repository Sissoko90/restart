package com.restart.payment_service.service.fournisseur.orange;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.payment_service.entity.Payment;
import com.restart.payment_service.enums.CodeErreurPaiement;
import com.restart.payment_service.enums.CodeFournisseur;
import com.restart.payment_service.enums.StatutPaiement;
import com.restart.payment_service.exception.PaiementException;
import com.restart.payment_service.exception.ReferenceUniqueDejaVueException;
import com.restart.payment_service.service.fournisseur.IFournisseurDePaiement;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Orange Money Web Pay.
 *
 * <h2>Flux</h2>
 * <ol>
 *   <li>token OAuth (client_credentials), mis en cache ~55 min (il vaut 1h) ;</li>
 *   <li>{@code initier} : POST /webpayment → pay_token, payment_url, notif_token ;</li>
 *   <li>le client paie sur {@code payment_url}, Orange notifie notre webhook ;</li>
 *   <li>{@code verifierStatut} : POST /transactionstatus → statut réel (fait foi).</li>
 * </ol>
 *
 * <p>Chaque appel sortant est borné par un délai ET protégé par un disjoncteur
 * ({@code orange-money}). Un REFUS métier d'Orange (clé marchande, devise) n'ouvre
 * pas le disjoncteur. L'{@code order_id} déjà vu (1204) remonte comme
 * {@link ReferenceUniqueDejaVueException} pour que le service régénère la
 * référence et réessaie une fois.
 *
 * <p>Les secrets ({@code basic-auth}, {@code merchant-key}) viennent de
 * l'environnement via {@code ${payment.orange.*}} — jamais en base ni au front.
 */
@Slf4j
@Component
public class OrangeMoneyProvider implements IFournisseurDePaiement {

    private static final String DISJONCTEUR = "orange-money";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;

    @Value("${payment.orange.oauth-url}")
    private String oauthUrl;
    @Value("${payment.orange.webpay-base-url}")
    private String webpayBaseUrl;
    @Value("${payment.orange.basic-auth:}")
    private String basicAuth;
    @Value("${payment.orange.merchant-key:}")
    private String merchantKey;
    @Value("${payment.orange.currency:XOF}")
    private String deviseParDefaut;
    @Value("${payment.urls.return}")
    private String returnUrl;
    @Value("${payment.urls.cancel}")
    private String cancelUrl;
    @Value("${payment.urls.notif}")
    private String notifUrl;
    @Value("${payment.orange.timeout-seconds:10}")
    private long timeoutSeconds;

    /** Cache paresseux du token (les @Value ne sont posés qu'après construction). */
    private volatile Mono<String> tokenCache;

    public OrangeMoneyProvider(WebClient fournisseursWebClient, IDisjoncteurSortant disjoncteurSortant) {
        this.webClient = fournisseursWebClient;
        this.disjoncteur = disjoncteurSortant;
    }

    @Override
    public CodeFournisseur code() {
        return CodeFournisseur.ORANGE_MONEY;
    }

    /**
     * Ajoute à l'URL de retour/annulation les identifiants permettant au front de
     * retrouver le paiement. Au retour on pose {@code paiement} (la source de
     * vérité, interrogée via {@code GET /payments/{id}}) et {@code commande} (repli
     * sur l'état de la commande) ; à l'annulation, {@code commande} suffit.
     * {@link UriComponentsBuilder} encode les valeurs et gère un éventuel
     * {@code ?} déjà présent dans l'URL de base.
     */
    private String avecParams(String base, Payment paiement, boolean retour) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(base);
        if (retour) {
            b.queryParam("paiement", paiement.getId());
        }
        b.queryParam("commande", paiement.getCommandeId());
        return b.build().encode().toUriString();
    }

    // ------------------------------------------------------------------
    // Token OAuth — mis en cache, rafraîchi avant expiration
    // ------------------------------------------------------------------
    private Mono<String> token() {
        Mono<String> courant = tokenCache;
        if (courant == null) {
            synchronized (this) {
                if (tokenCache == null) {
                    // Valeur cachée 55 min (le token vaut 1h) ; une ERREUR n'est
                    // PAS cachée (ttl 0) — sinon une panne momentanée bloquerait
                    // les paiements 55 min.
                    tokenCache = recupererToken().cache(
                            v -> Duration.ofMinutes(55),
                            e -> Duration.ZERO,
                            () -> Duration.ZERO);
                }
                courant = tokenCache;
            }
        }
        return courant;
    }

    private Mono<String> recupererToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        Mono<String> appel = webClient.post()
                .uri(oauthUrl)
                .header("Authorization", "Basic " + basicAuth)
                .accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .bodyValue(form)
                .retrieve()
                .bodyToMono(OrangeMessages.TokenResponse.class)
                .flatMap(t -> (t.accessToken() == null || t.accessToken().isBlank())
                        ? Mono.error(new PaiementException(CodeErreurPaiement.FOURNISSEUR_INDISPONIBLE,
                                "Token Orange vide"))
                        : Mono.just(t.accessToken()))
                .timeout(Duration.ofSeconds(timeoutSeconds));
        return disjoncteur.proteger(DISJONCTEUR, appel);
    }

    /**
     * Référence COURTE et alphanumérique envoyée à Orange dans le champ
     * {@code reference}. Orange contraint la syntaxe de ce champ : un
     * {@code referenceUnique} complet (UUID de commande + suffixe) est refusé
     * « code 24 : reference bad syntax ». On garde l'{@code order_id} long et
     * unique (lui n'est pas contraint), mais on dérive ici une référence de 15
     * caractères max, alphanumérique, à partir du referenceUnique (donc
     * régénérée avec lui au réessai 1204). Elle sert d'affichage/support : la
     * corrélation se fait par {@code notif_token} (webhook) et {@code txnid}
     * (statut), jamais par cette référence.
     */
    private String referenceCourte(Payment paiement) {
        String brut = paiement.getReferenceUnique().replaceAll("[^A-Za-z0-9]", "");
        String queue = brut.length() > 12 ? brut.substring(brut.length() - 12) : brut;
        return "SNK" + queue;
    }

    // ------------------------------------------------------------------
    // Initiation
    // ------------------------------------------------------------------
    @Override
    public Mono<Payment> initier(Payment paiement) {
        String devise = paiement.getDevise() != null ? paiement.getDevise() : deviseParDefaut;
        // URLs de retour/annulation PAR paiement : le navigateur revient sur le
        // front avec de quoi retrouver le paiement (source de vérité) et, à défaut,
        // la commande. L'id et le commandeId sont posés dès la construction du
        // Payment (clé assignée par l'application), donc disponibles ici.
        String returnParPaiement = avecParams(returnUrl, paiement, true);
        String cancelParPaiement = avecParams(cancelUrl, paiement, false);
        OrangeMessages.WebpaymentRequest corps = new OrangeMessages.WebpaymentRequest(
                merchantKey,
                devise,
                paiement.getReferenceUnique(),
                paiement.getMontant(),
                returnParPaiement,
                cancelParPaiement,
                notifUrl,
                langOrange(paiement),
                referenceCourte(paiement));

        return token().flatMap(jeton -> {
            Mono<OrangeMessages.WebpaymentResponse> appel = webClient.post()
                    .uri(webpayBaseUrl + "/webpayment")
                    .header("Authorization", "Bearer " + jeton)
                    .accept(MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(corps)
                    .retrieve()
                    .onStatus(s -> s.isError(), reponse -> reponse.bodyToMono(String.class)
                            .defaultIfEmpty("")
                            .flatMap(body -> Mono.error(mapperErreurInitiation(body))))
                    .bodyToMono(OrangeMessages.WebpaymentResponse.class)
                    .timeout(Duration.ofSeconds(timeoutSeconds));
            return disjoncteur.proteger(DISJONCTEUR, appel);
        }).map(reponse -> {
            paiement.setPayToken(reponse.payToken());
            paiement.setPaymentUrl(reponse.paymentUrl());
            paiement.setNotifToken(reponse.notifToken());
            paiement.setStatut(StatutPaiement.INITIEE.name());
            return paiement;
        });
    }

    /**
     * Traduit une erreur Orange à l'initiation. 1204 (order_id déjà vu) →
     * {@link ReferenceUniqueDejaVueException} (le service réessaie) ; 1202/1203 et
     * autres refus → {@link CodeErreurPaiement#INITIATION_REFUSEE} (métier, ne pas
     * ouvrir le disjoncteur).
     */
    private Throwable mapperErreurInitiation(String body) {
        int codeApi = codeApiOrange(body);
        if (codeApi == 1204) {
            return new ReferenceUniqueDejaVueException("order_id déjà vu (Orange 1204)");
        }
        return new PaiementException(CodeErreurPaiement.INITIATION_REFUSEE,
                "Orange a refusé l'initiation (code " + codeApi + ")");
    }

    private int codeApiOrange(String body) {
        if (body == null || body.isBlank()) {
            return -1;
        }
        try {
            JsonNode noeud = JSON.readTree(body);
            JsonNode code = noeud.get("code");
            return code != null && code.isInt() ? code.asInt() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------
    // Consultation du statut (fait foi)
    // ------------------------------------------------------------------
    @Override
    public Mono<StatutPaiement> verifierStatut(Payment paiement) {
        OrangeMessages.StatusRequest corps = new OrangeMessages.StatusRequest(
                paiement.getReferenceUnique(), paiement.getMontant(), paiement.getPayToken());
        return token().flatMap(jeton -> {
            Mono<OrangeMessages.StatusResponse> appel = webClient.post()
                    .uri(webpayBaseUrl + "/transactionstatus")
                    .header("Authorization", "Bearer " + jeton)
                    .accept(MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(corps)
                    .retrieve()
                    .bodyToMono(OrangeMessages.StatusResponse.class)
                    .timeout(Duration.ofSeconds(timeoutSeconds));
            return disjoncteur.proteger(DISJONCTEUR, appel);
        }).map(reponse -> mapperStatut(reponse.status()));
    }

    /** INITIATED/PENDING/EXPIRED/SUCCESS/FAILED → statut interne. */
    static StatutPaiement mapperStatut(String statutOrange) {
        if (statutOrange == null) {
            return StatutPaiement.EN_ATTENTE;
        }
        return switch (statutOrange.toUpperCase()) {
            case "SUCCESS" -> StatutPaiement.REUSSIE;
            case "FAILED" -> StatutPaiement.ECHOUEE;
            case "EXPIRED" -> StatutPaiement.EXPIREE;
            case "INITIATED" -> StatutPaiement.INITIEE;
            default -> StatutPaiement.EN_ATTENTE; // PENDING, inconnu
        };
    }

    /**
     * Orange n'accepte que {@code fr} ou {@code en}. L'arabe ({@code ar}) — langue
     * possible côté utilisateur mais absente de l'opérateur — est renvoyé en
     * {@code en}. Toute autre valeur (ou absence) → {@code fr} par défaut.
     */
    static String langOrange(Payment paiement) {
        String lang = paiement.getLang();
        if (lang == null) {
            return "fr";
        }
        return switch (lang.toLowerCase()) {
            case "en", "ar" -> "en";
            default -> "fr";
        };
    }
}
