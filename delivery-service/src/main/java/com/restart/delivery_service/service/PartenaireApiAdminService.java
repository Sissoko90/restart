package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.response.PartenaireResponses.CleApiEmise;
import com.restart.delivery_service.dto.response.PartenaireResponses.CleApiResume;
import com.restart.delivery_service.entities.PartenaireApiCredential;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.PartenaireApiCredentialRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * L'administration des clés d'API d'un partenaire (ADMIN / SUPER_ADMIN).
 *
 * <p>Émettre une clé (secret rendu UNE fois), lister les clés existantes (sans
 * jamais le secret), révoquer une clé compromise. L'émission délègue à
 * {@link PartenaireApiAuthService} qui exige un partenaire recevable (sinon 404) ;
 * la révocation est ciblée sur {@code (cleId, partenaireId)} : révoquer la clé
 * d'un autre partenaire ne touche rien (0 ligne → 404).
 */
@Service
public class PartenaireApiAdminService {

    private final PartenaireApiAuthService authentification;
    private final PartenaireApiCredentialRepository credentials;

    public PartenaireApiAdminService(PartenaireApiAuthService authentification,
                                     PartenaireApiCredentialRepository credentials) {
        this.authentification = authentification;
        this.credentials = credentials;
    }

    /** Émet une clé pour un partenaire recevable ; rend le secret en clair une seule fois. */
    public Mono<CleApiEmise> emettre(UUID partenaireId, String libelle) {
        return authentification.emettre(partenaireId, libelle)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(e -> new CleApiEmise(
                        e.credential().getId(),
                        e.credential().getLibelle(),
                        e.credential().getClePublique(),
                        e.secret()));
    }

    /** Les clés d'un partenaire (actives et révoquées), plus récentes d'abord — SANS secret. */
    public Flux<CleApiResume> lister(UUID partenaireId) {
        return credentials.findByPartenaireIdOrderByCreatedAtDesc(partenaireId)
                .map(PartenaireApiAdminService::versResume);
    }

    /**
     * Révoque une clé du partenaire. 404 si la clé n'existe pas, n'est pas à ce
     * partenaire, ou était déjà révoquée (0 ligne touchée) — réponse opaque.
     */
    public Mono<Void> revoquer(UUID partenaireId, UUID cleId) {
        return credentials.revoquer(cleId, partenaireId)
                .flatMap(lignes -> lignes > 0
                        ? Mono.empty()
                        : Mono.error(DeliveryException.introuvable()));
    }

    private static CleApiResume versResume(PartenaireApiCredential c) {
        return new CleApiResume(
                c.getId(),
                c.getLibelle(),
                c.getClePublique(),
                Boolean.TRUE.equals(c.getActif()),
                c.getRevoqueLe(),
                c.getCreatedAt());
    }
}
