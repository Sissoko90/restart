package com.restart.delivery_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.delivery_service.dto.response.PartenaireResponses.WebhookConfigEmis;
import com.restart.delivery_service.dto.response.PartenaireResponses.WebhookConfigResume;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.entities.PartenaireWebhook;
import com.restart.delivery_service.entities.WebhookEnvoi;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.PartenaireWebhookRepository;
import com.restart.delivery_service.repository.WebhookEnvoiRepository;
import com.restart.delivery_service.util.ValidationUrlWebhook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;

/**
 * La configuration des webhooks d'un partenaire ET l'enfilement des événements à
 * lui notifier.
 *
 * <h2>Configurer (admin)</h2>
 *
 * {@code definir} pose l'URL de rappel (validée anti-SSRF) et, à la création,
 * tire un secret de signature CSPRNG. {@code roter} renouvelle ce secret. Le
 * secret est rendu à l'admin (pour le transmettre au partenaire) ; il est stocké
 * récupérable car il sert à SIGNER chaque envoi (voir {@code PartenaireWebhook}).
 *
 * <h2>Enfiler (déclencheurs métier)</h2>
 *
 * {@code enfiler} écrit une ligne d'outbox {@code A_ENVOYER} si — et seulement
 * si — le partenaire a une config ACTIVE. Sans config, l'événement est ignoré en
 * silence (le partenaire n'a pas demandé à être notifié). Best-effort : un échec
 * d'enfilement ne doit pas faire échouer l'action métier qui l'a déclenché.
 * Le relais {@code RelaisWebhooksPartenaire} se charge de l'envoi fiable.
 */
@Service
public class WebhookPartenaireService {

    private static final Logger log = LoggerFactory.getLogger(WebhookPartenaireService.class);

    private final PartenaireWebhookRepository configs;
    private final WebhookEnvoiRepository envois;
    private final PartenaireRepository partenaires;
    private final ValidationUrlWebhook validationUrl;
    private final ObjectMapper json;
    private final SecureRandom aleatoire = new SecureRandom();

    public WebhookPartenaireService(PartenaireWebhookRepository configs,
                                    WebhookEnvoiRepository envois,
                                    PartenaireRepository partenaires,
                                    ValidationUrlWebhook validationUrl,
                                    ObjectMapper json) {
        this.configs = configs;
        this.envois = envois;
        this.partenaires = partenaires;
        this.validationUrl = validationUrl;
        this.json = json;
    }

    /**
     * Pose ou met à jour l'URL de rappel. À la création, tire un secret ; à la
     * mise à jour, conserve le secret existant (la vérification du partenaire ne
     * casse pas). L'URL est validée anti-SSRF avant toute écriture (400 sinon).
     */
    public Mono<WebhookConfigEmis> definir(UUID partenaireId, String url) {
        return exigerPartenaireRecevable(partenaireId)
                .then(validationUrl.exigerAutorisee(url))
                .then(Mono.defer(() -> configs.findByPartenaireId(partenaireId)))
                .flatMap(existante -> {
                    existante.setUrl(url.trim());
                    existante.setActif(true);
                    return configs.save(existante);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    PartenaireWebhook c = new PartenaireWebhook();
                    c.setPartenaireId(partenaireId);
                    c.setUrl(url.trim());
                    c.setSigningSecret(nouveauSecret());
                    c.setActif(true);
                    c.preparerAvantEcriture();
                    return configs.save(c);
                }))
                .map(c -> new WebhookConfigEmis(c.getUrl(), Boolean.TRUE.equals(c.getActif()),
                        c.getSigningSecret()));
    }

    /** Renouvelle le secret de signature. 404 si le partenaire n'a pas de config. */
    public Mono<WebhookConfigEmis> roter(UUID partenaireId) {
        return exigerPartenaireRecevable(partenaireId)
                .then(Mono.defer(() -> configs.findByPartenaireId(partenaireId)))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(c -> {
                    c.setSigningSecret(nouveauSecret());
                    return configs.save(c);
                })
                .map(c -> new WebhookConfigEmis(c.getUrl(), Boolean.TRUE.equals(c.getActif()),
                        c.getSigningSecret()));
    }

    /** La config en lecture, SANS le secret. 404 si aucune. */
    public Mono<WebhookConfigResume> voir(UUID partenaireId) {
        return configs.findByPartenaireId(partenaireId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(c -> new WebhookConfigResume(c.getUrl(), Boolean.TRUE.equals(c.getActif()),
                        c.getCreatedAt(), c.getUpdatedAt()));
    }

    /** Désactive les rappels (sans perdre l'URL ni le secret). 404 si aucune config. */
    public Mono<Void> desactiver(UUID partenaireId) {
        return configs.findByPartenaireId(partenaireId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(c -> {
                    c.setActif(false);
                    return configs.save(c);
                })
                .then();
    }

    /**
     * Enfile un événement à notifier au partenaire, SI sa config est active. Sans
     * config active, rien n'est écrit (ignoré en silence). Best-effort : toute
     * erreur est avalée et journalée, pour ne jamais faire échouer l'action métier
     * déclenchante.
     */
    public Mono<Void> enfiler(UUID partenaireId, String typeEvenement, Object payload) {
        if (partenaireId == null) {
            return Mono.empty();
        }
        return partenaires.findById(partenaireId)
                .filter(this::recevable)
                .flatMap(p -> configs.findByPartenaireIdAndActifTrue(partenaireId))
                .flatMap(config -> {
                    final String corps;
                    try {
                        corps = json.writeValueAsString(payload);
                    } catch (Exception e) {
                        log.warn("Webhook {} non sérialisable ({})",
                                typeEvenement, e.getClass().getSimpleName());
                        return Mono.empty();
                    }
                    WebhookEnvoi envoi = new WebhookEnvoi();
                    envoi.setPartenaireId(partenaireId);
                    envoi.setUrl(config.getUrl());
                    envoi.setTypeEvenement(typeEvenement);
                    envoi.setPayload(corps);
                    envoi.setStatut("A_ENVOYER");
                    envoi.setTentatives(0);
                    envoi.setProchaineTentativeLe(LocalDateTime.now());
                    envoi.preparerAvantEcriture();
                    return envois.save(envoi).then();
                })
                .onErrorResume(e -> {
                    log.warn("Enfilement webhook {} échoué ({})",
                            typeEvenement, e.getClass().getSimpleName());
                    return Mono.empty();
                })
                .then();
    }

    /**
     * Exige un partenaire recevable, sinon 404 (jamais 403 : hors périmètre =
     * introuvable, même règle IDOR que le reste de delivery). On ne configure, ni
     * ne fait tourner un secret de rappel, QUE pour un partenaire approuvé, actif
     * et non effacé — un partenaire suspendu ou anonymisé n'a aucune notification
     * à recevoir.
     */
    private Mono<Void> exigerPartenaireRecevable(UUID partenaireId) {
        return partenaires.findById(partenaireId)
                .filter(this::recevable)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .then();
    }

    /** Approuvé, actif et non anonymisé — même règle que le reste du portail partenaire. */
    private boolean recevable(Partenaire p) {
        return p.getStatut() == StatutPartenaire.APPROUVE
                && Boolean.TRUE.equals(p.getActif())
                && p.getAnonymiseLe() == null;
    }

    private String nouveauSecret() {
        byte[] buf = new byte[32];
        aleatoire.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }
}
