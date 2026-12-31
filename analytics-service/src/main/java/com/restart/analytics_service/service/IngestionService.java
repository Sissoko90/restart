package com.restart.analytics_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.analytics_service.client.ClientSettingConsentement;
import com.restart.analytics_service.dto.request.EvenementRequest;
import com.restart.analytics_service.entities.EvenementAnalytique;
import com.restart.analytics_service.eventcatalog.CatalogueEvenements;
import com.restart.analytics_service.eventcatalog.TypeEvenement;
import com.restart.analytics_service.repository.EvenementAnalytiqueRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Ingestion d'un evenement comportemental : valider → gate consentement →
 * pseudonymiser → ecrire. Entierement non-bloquant.
 *
 * <h2>L'ordre compte, et le gate est fail-closed</h2>
 *
 * On valide le type D'ABORD (un type inconnu est un 400, pas un silence), puis on
 * demande le consentement {@code analytics}. Refuse ou incertain → on NE stocke
 * RIEN et on rend {@code false} (le controleur repond 202 : « recu, non
 * conserve »). Accorde → on ecrit l'evenement pseudonymise.
 */
@Service
@Slf4j
public class IngestionService {

    private final CatalogueEvenements catalogue;
    private final PseudonymisationService pseudo;
    private final ClientSettingConsentement consentement;
    private final EvenementAnalytiqueRepository evenements;
    private final ObjectMapper objectMapper;
    /** Zones acceptees pour le classement (normalisees en minuscules). Vide = pas de filtre. */
    private final Set<String> zonesAutorisees;

    public IngestionService(CatalogueEvenements catalogue,
                            PseudonymisationService pseudo,
                            ClientSettingConsentement consentement,
                            EvenementAnalytiqueRepository evenements,
                            ObjectMapper objectMapper,
                            @Value("${analytics.zones-autorisees:}") Set<String> zonesAutorisees) {
        this.catalogue = catalogue;
        this.pseudo = pseudo;
        this.consentement = consentement;
        this.evenements = evenements;
        this.objectMapper = objectMapper;
        this.zonesAutorisees = zonesAutorisees == null ? Set.of()
                : zonesAutorisees.stream()
                        .filter(z -> z != null && !z.isBlank())
                        .map(z -> z.trim().toLowerCase(Locale.ROOT))
                        .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * @return {@code true} si l'evenement a ete stocke, {@code false} s'il a ete
     *         ignore (consentement refuse/incertain)
     */
    public Mono<Boolean> ingerer(EvenementRequest requete, String authUserId) {
        // fromCallable : la validation (pure memoire) propage son RefusExplique en
        // signal d'erreur, capte par GlobalExceptionHandler (400).
        return Mono.fromCallable(() -> catalogue.valider(requete))
                .flatMap(type -> consentement.analytiqueAccorde(authUserId)
                        .flatMap(accorde -> {
                            if (!accorde) {
                                log.debug("Evenement {} ignore : consentement analytics non accorde",
                                        type.libelle());
                                return Mono.just(false);
                            }
                            return ecrire(requete, type, authUserId).thenReturn(true);
                        }));
    }

    private Mono<EvenementAnalytique> ecrire(EvenementRequest requete, TypeEvenement type,
                                             String authUserId) {
        return Mono.fromCallable(() -> {
            EvenementAnalytique e = new EvenementAnalytique();
            e.setType(type.libelle());
            e.setSujetPseudonyme(pseudo.pseudonymiser(authUserId));
            e.setProduitId(requete.produitId());
            e.setCategorieId(requete.categorieId());
            e.setBoutiqueId(requete.boutiqueId());
            e.setZone(zoneRetenue(requete.zone()));
            e.setSessionId(requete.sessionId());
            // L'horodatage client n'est PAS fiable : il pilote la fenetre de
            // popularite (168 h). Sans borne, un client consentant pourrait
            // post-dater ses evenements pour les garder « frais » indefiniment et
            // peser sur le classement bien au-dela de leur age reel. On refuse donc
            // le futur (on ramene a l'instant serveur) ; un evenement date dans le
            // passe est inoffensif (il quitte la fenetre plus tot). Comparaison en
            // Instant pour ne pas melanger les fuseaux (le defaut nul etait en zone
            // systeme, le client en UTC).
            Instant maintenant = Instant.now();
            Instant occurrence = requete.occurredAt() == null ? maintenant : requete.occurredAt();
            if (occurrence.isAfter(maintenant)) {
                occurrence = maintenant;
            }
            e.setOccurredAt(LocalDateTime.ofInstant(occurrence, ZoneOffset.UTC));
            e.setPayload(requete.payload() == null ? null
                    : objectMapper.writeValueAsString(requete.payload()));
            return e;
        }).flatMap(evenements::save);
    }

    /**
     * La zone retenue pour le classement : normalisee en minuscules, et — si une
     * allowlist est configuree — ecartee (ramenee a nul) quand elle n'en fait pas
     * partie. L'evenement compte alors globalement, mais PAS dans un classement de
     * zone : une zone inconnue (typo, valeur forgee) ne cree aucune cle Redis. La
     * zone vient du client ; geo-service en reste la source de verite, refletee par
     * {@code analytics.zones-autorisees}.
     */
    private String zoneRetenue(String zoneBrute) {
        if (zoneBrute == null) {
            return null;
        }
        String zone = zoneBrute.trim().toLowerCase(Locale.ROOT);
        if (zone.isEmpty()) {
            return null;
        }
        if (!zonesAutorisees.isEmpty() && !zonesAutorisees.contains(zone)) {
            log.debug("Zone « {} » hors allowlist : comptee au global, pas par zone", zone);
            return null;
        }
        return zone;
    }
}
