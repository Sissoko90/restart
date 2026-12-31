package com.restart.delivery_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.exception.RefusExplique;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Le coffre à documents (media-service) : il dit si un compte a déposé une liste
 * de pièces. delivery porte la POLITIQUE (quelles pièces un partenaire doit
 * fournir) ; media n'est que le coffre.
 *
 * <h2>Appel sortant vers {@code /internal}, FAIL-CLOSED</h2>
 *
 * {@code POST ${media-service.url}/internal/media/pieces-completes}, en-tête
 * {@code X-Internal-Secret}, disjoncteur dédié — jamais par la passerelle.
 *
 * <p>Contrairement à la fiche de collecte (best-effort), ce contrôle est un
 * <b>garde-fou</b> : il décide si une adhésion peut être approuvée. Une panne de
 * media ne doit donc PAS laisser passer l'approbation comme si les pièces étaient
 * complètes — ce serait rendre « obligatoire » contournable par une panne. Une
 * erreur ou une configuration absente lève {@link DeliveryException#dependanceIndisponible}
 * (503) : l'admin réessaiera, l'adhésion reste en attente.
 */
@Component
public class ClientMedia {

    private static final Logger log = LoggerFactory.getLogger(ClientMedia.class);

    static final String DISJONCTEUR = "media-service-pieces";
    static final String CHEMIN = "/internal/media/pieces-completes";
    static final String CHEMIN_PROPRIETAIRE = "/internal/media/verifier-proprietaire";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientMedia(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${media-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${media-service.timeout-seconds:3}") long delaiEnSecondes) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);

        if (this.urlDuService.isBlank()) {
            log.warn("media-service.url n'est pas configuré : le contrôle des pièces "
                    + "obligatoires refusera toute approbation (fail-closed).");
        }
    }

    /**
     * Les pièces manquantes parmi {@code types} pour ce compte. Fail-closed : une
     * panne (ou une URL absente) lève 503, jamais un verdict « complet » par
     * défaut.
     */
    public Mono<PiecesVerdict> piecesManquantes(String userId, List<String> types) {
        if (urlDuService.isBlank()) {
            return Mono.error(DeliveryException.dependanceIndisponible("media-service (non configuré)"));
        }

        Mono<PiecesVerdict> appel = webClient.post()
                .uri(urlDuService + CHEMIN)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(Map.of("userId", userId, "types", types))
                .retrieve()
                .bodyToMono(PiecesVerdict.class);

        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("media-service indisponible ({}) : approbation partenaire refusée "
                            + "(fail-closed)", erreur.getClass().getSimpleName());
                    return Mono.error(DeliveryException.dependanceIndisponible("media-service"));
                });
    }

    /** Ce que media renvoie : complétude et liste des types encore manquants. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PiecesVerdict(boolean complet, List<String> manquantes) {
    }

    /**
     * Exige que CHAQUE référence média jointe appartienne bien à {@code proprietaire}
     * ET porte le type attendu (carte {@code documentId → code de type}). C'est le
     * garde-fou qui empêche un partenaire de référencer la pièce d'autrui, ou un
     * document d'un autre type que le champ visé (p. ex. une photo là où une carte
     * grise est attendue).
     *
     * <h3>FAIL-CLOSED</h3>
     *
     * Les références nulles sont ignorées (champ non renseigné). Une carte sans
     * aucune référence réelle passe sans appel réseau. Sinon : media indisponible
     * ou non configuré → 503 (l'enregistrement est refusé, à retenter) ; la moindre
     * référence NON confirmée (inexistante, d'un tiers, ou de type différent) → 400
     * opaque. On n'approuve jamais une pièce faute de pouvoir la vérifier.
     */
    public Mono<Void> exigerProprietaire(String proprietaire, Map<String, String> references) {
        Map<String, String> aVerifier = new LinkedHashMap<>();
        if (references != null) {
            references.forEach((documentId, type) -> {
                if (documentId != null && !documentId.isBlank() && type != null && !type.isBlank()) {
                    aVerifier.put(documentId, type);
                }
            });
        }
        if (aVerifier.isEmpty()) {
            return Mono.empty();
        }
        if (urlDuService.isBlank() || proprietaire == null || proprietaire.isBlank()) {
            return Mono.error(DeliveryException.dependanceIndisponible("media-service (non configuré)"));
        }

        Mono<ReponseProprietaire> appel = webClient.post()
                .uri(urlDuService + CHEMIN_PROPRIETAIRE)
                .header(EN_TETE_SECRET, secretInterne)
                .bodyValue(Map.of("proprietaire", proprietaire, "references", aVerifier))
                .retrieve()
                .bodyToMono(ReponseProprietaire.class);

        // Le mapping « panne → 503 » n'enveloppe QUE l'appel réseau (et le
        // disjoncteur) : le refus métier (400) est décidé APRÈS, dans le flatMap,
        // pour ne pas être transformé à son tour en 503.
        Mono<ReponseProprietaire> protege = disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorMap(erreur -> !(erreur instanceof DeliveryException), erreur -> {
                    log.warn("media-service indisponible ({}) : vérification de propriété refusée "
                            + "(fail-closed)", erreur.getClass().getSimpleName());
                    return DeliveryException.dependanceIndisponible("media-service");
                });

        return protege.flatMap(reponse -> {
            Set<String> valides = new HashSet<>(reponse.valides() == null ? List.of() : reponse.valides());
            boolean toutesConfirmees = aVerifier.keySet().stream().allMatch(valides::contains);
            if (!toutesConfirmees) {
                return Mono.<Void>error(RefusExplique.demandeInvalide(
                        "Pièce jointe invalide ou non autorisée"));
            }
            return Mono.<Void>empty();
        });
    }

    /** Les documentId que media confirme (propriétaire + type attendu). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReponseProprietaire(List<String> valides) {
    }
}
