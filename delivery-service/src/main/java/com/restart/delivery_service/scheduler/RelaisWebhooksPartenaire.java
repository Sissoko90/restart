package com.restart.delivery_service.scheduler;

import com.restart.commons.security.HMACSignatureUtil;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.entities.WebhookEnvoi;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.PartenaireWebhookRepository;
import com.restart.delivery_service.repository.WebhookEnvoiRepository;
import com.restart.delivery_service.util.ValidationUrlWebhook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Le relais des webhooks sortants : POSTe les envois dus vers l'URL du partenaire,
 * signés en HMAC, avec réessai à backoff exponentiel.
 *
 * <h2>Envoi fiable, au moins une fois</h2>
 *
 * On lit les lignes {@code A_ENVOYER} échues, on les POSTe, on marque {@code ENVOYE}
 * au succès. Un échec repousse la prochaine tentative (backoff) ; au plafond, la
 * ligne passe {@code ECHEC}. Chaque transition est une écriture CIBLÉE gardée sur
 * {@code A_ENVOYER} (pas de relecture-réécriture), donc un double passage ne
 * renvoie pas deux fois. Le partenaire doit être idempotent sur l'{@code id} de
 * l'envoi (en-tête {@code X-Webhook-Id}).
 *
 * <h2>Anti-SSRF à l'envoi</h2>
 *
 * L'URL est revalidée juste avant chaque POST (une entrée DNS a pu être rebasculée
 * vers une cible interne depuis l'enfilement). Le client ne suit pas les
 * redirections (défaut WebFlux) : un 3xx ne peut pas détourner l'appel.
 *
 * <h2>Signature</h2>
 *
 * {@code X-Webhook-Signature = HMAC-SHA256(secret, timestamp + "." + corps)} avec
 * le secret COURANT de la config (la rotation prend donc effet immédiatement). Le
 * partenaire recalcule la même chose pour authentifier l'appel.
 *
 * <p>{@code fixedDelayString} : le délai court après la fin du passage, pour qu'un
 * passage lent n'en déclenche pas un second en parallèle.
 */
@Component
public class RelaisWebhooksPartenaire {

    private static final Logger log = LoggerFactory.getLogger(RelaisWebhooksPartenaire.class);

    private final WebhookEnvoiRepository envois;
    private final PartenaireWebhookRepository configs;
    private final PartenaireRepository partenaires;
    private final HMACSignatureUtil hmac;
    private final ValidationUrlWebhook validationUrl;
    private final WebClient webClient;

    private final int lot;
    private final int tentativesMax;
    private final long backoffBaseSecondes;
    private final Duration delaiMaximal;

    public RelaisWebhooksPartenaire(
            WebhookEnvoiRepository envois,
            PartenaireWebhookRepository configs,
            PartenaireRepository partenaires,
            HMACSignatureUtil hmac,
            ValidationUrlWebhook validationUrl,
            WebClient.Builder constructeurWebClient,
            @Value("${delivery.webhook.lot:20}") int lot,
            @Value("${delivery.webhook.tentatives-max:6}") int tentativesMax,
            @Value("${delivery.webhook.backoff-base-secondes:60}") long backoffBaseSecondes,
            @Value("${delivery.webhook.timeout-secondes:5}") long timeoutSecondes) {
        this.envois = envois;
        this.configs = configs;
        this.partenaires = partenaires;
        this.hmac = hmac;
        this.validationUrl = validationUrl;
        this.webClient = constructeurWebClient.build();
        this.lot = lot;
        this.tentativesMax = tentativesMax;
        this.backoffBaseSecondes = backoffBaseSecondes;
        this.delaiMaximal = Duration.ofSeconds(timeoutSecondes);
    }

    @Scheduled(fixedDelayString = "${delivery.webhook.relais-ms:30000}",
            initialDelayString = "${delivery.webhook.relais-ms:30000}")
    public void relancer() {
        envois.dus(LocalDateTime.now(), lot)
                // concatMap : envois traités en série, pour borner la charge
                // sortante et ne pas ouvrir un POST par ligne simultanément.
                .concatMap(this::traiter)
                .subscribe(
                        ok -> { },
                        erreur -> log.error("Relais webhooks interrompu", erreur));
    }

    private Mono<Void> traiter(WebhookEnvoi envoi) {
        return validationUrl.exigerAutorisee(envoi.getUrl())
                // Le partenaire doit TOUJOURS être recevable à l'INSTANT de l'envoi :
                // une suspension ou un effacement survenus depuis l'enfilement doivent
                // couper la notification (sinon on notifie un partenaire banni/effacé).
                .then(partenaires.findById(envoi.getPartenaireId()).filter(this::recevable))
                // Config courante : secret de signature (rotation prise en compte).
                .flatMap(p -> configs.findByPartenaireIdAndActifTrue(envoi.getPartenaireId()))
                .flatMap(config -> envoyer(envoi, config.getSigningSecret()))
                // Partenaire non recevable, config inactive, ou URL devenue interne : échec.
                .switchIfEmpty(Mono.defer(() -> apresEchec(envoi,
                        "Partenaire non recevable, config inactive ou URL non autorisée")))
                .onErrorResume(e -> apresEchec(envoi, bref(e)))
                .then();
    }

    /** Approuvé, actif et non anonymisé — même règle que le reste du portail partenaire. */
    private boolean recevable(Partenaire p) {
        return p.getStatut() == StatutPartenaire.APPROUVE
                && Boolean.TRUE.equals(p.getActif())
                && p.getAnonymiseLe() == null;
    }

    private Mono<Void> envoyer(WebhookEnvoi envoi, String secret) {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String signature = hmac.generateSignature(secret, timestamp + "." + envoi.getPayload());

        return webClient.post()
                .uri(envoi.getUrl())
                .header("X-Webhook-Id", envoi.getId().toString())
                .header("X-Webhook-Event", envoi.getTypeEvenement())
                .header("X-Webhook-Timestamp", timestamp)
                .header("X-Webhook-Signature", signature)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(envoi.getPayload())
                .retrieve()
                .toBodilessEntity()
                .timeout(delaiMaximal)
                .flatMap(reponse -> envois.marquerEnvoye(envoi.getId()).then())
                .onErrorResume(e -> apresEchec(envoi, bref(e)));
    }

    /** Repousse (backoff) tant qu'on n'a pas atteint le plafond ; sinon ECHEC. */
    private Mono<Void> apresEchec(WebhookEnvoi envoi, String erreur) {
        int tentativeCourante = envoi.getTentatives() == null ? 0 : envoi.getTentatives();
        if (tentativeCourante + 1 >= tentativesMax) {
            log.warn("Webhook {} abandonné après {} tentative(s) : {}",
                    envoi.getId(), tentativeCourante + 1, erreur);
            return envois.marquerEchec(envoi.getId(), tronquer(erreur)).then();
        }
        LocalDateTime prochaine = LocalDateTime.now().plusSeconds(backoff(tentativeCourante));
        return envois.reprogrammer(envoi.getId(), prochaine, tronquer(erreur)).then();
    }

    /** base * 2^tentatives, plafonné à 1 h, pour ne pas repousser indéfiniment. */
    private long backoff(int tentatives) {
        long facteur = 1L << Math.min(tentatives, 10);
        return Math.min(backoffBaseSecondes * facteur, 3600L);
    }

    /**
     * Résumé d'erreur SANS le message de l'exception : celui-ci peut contenir
     * l'URL ou l'IP résolue de la cible, qu'on ne veut ni journaliser ni stocker
     * dans {@code derniere_erreur} (fuite d'information interne). Pour une réponse
     * HTTP d'erreur, on garde le code (diagnostic utile) ; sinon le seul nom de
     * classe (délai dépassé, connexion refusée, hôte inconnu…).
     */
    private static String bref(Throwable e) {
        if (e instanceof WebClientResponseException réponse) {
            return "HTTP " + réponse.getStatusCode().value();
        }
        return e.getClass().getSimpleName();
    }

    private static String tronquer(String s) {
        return s == null ? null : (s.length() > 500 ? s.substring(0, 500) : s);
    }
}
