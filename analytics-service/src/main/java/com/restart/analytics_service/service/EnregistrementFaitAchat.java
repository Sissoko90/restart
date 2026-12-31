package com.restart.analytics_service.service;

import com.restart.analytics_service.entities.FaitAchat;
import com.restart.analytics_service.repository.FaitAchatRepository;
import com.restart.analytics_service.repository.InboxRepository;
import com.restart.commons.livraison.CommandePayeeEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Transforme un {@code order.paid} en fait d'achat, IDEMPOTENT.
 *
 * <h2>Idempotence via l'inbox</h2>
 *
 * {@code INSERT ... ON CONFLICT DO NOTHING} sur l'identifiant de commande : 0
 * ligne touchee = deja vu, on absorbe. Double verrou avec la contrainte UNIQUE de
 * {@code fait_achat.commande_id}. Un rejeu Kafka ne cree donc jamais deux faits.
 *
 * <h2>Pseudonymise, jamais nominatif</h2>
 *
 * L'acheteur ({@code acheteurAuthUserId}) est pseudonymise avant stockage, pour
 * rejoindre l'effacement et l'export RGPD par recalcul du pseudonyme.
 */
@Service
@Slf4j
public class EnregistrementFaitAchat {

    private static final String TYPE = "order.paid";

    private final InboxRepository inbox;
    private final FaitAchatRepository faits;
    private final PseudonymisationService pseudo;

    public EnregistrementFaitAchat(InboxRepository inbox,
                                   FaitAchatRepository faits,
                                   PseudonymisationService pseudo) {
        this.inbox = inbox;
        this.faits = faits;
        this.pseudo = pseudo;
    }

    public Mono<Void> enregistrer(CommandePayeeEvent event) {
        UUID commandeId;
        try {
            commandeId = UUID.fromString(event.commandeId());
        } catch (IllegalArgumentException | NullPointerException e) {
            // Reference illisible : issue DEFINITIVE, on absorbe (l'appelant acquitte).
            log.warn("order.paid ignore : identifiant de commande illisible « {} »",
                    event.commandeId());
            return Mono.empty();
        }

        return inbox.enregistrerSiNouveau(commandeId.toString(), TYPE)
                .flatMap(nouveau -> {
                    if (nouveau == 0) {
                        log.info("Fait d'achat deja enregistre pour la commande {} : absorbe",
                                commandeId);
                        return Mono.empty();
                    }
                    return faits.save(construire(event, commandeId)).then();
                });
    }

    private FaitAchat construire(CommandePayeeEvent event, UUID commandeId) {
        FaitAchat fait = new FaitAchat();
        fait.setCommandeId(commandeId);
        fait.setSujetPseudonyme(pseudo.pseudonymiser(event.acheteurAuthUserId()));
        fait.setBoutiqueId(parseUuid(event.boutiqueId()));
        fait.setPays(event.pays());
        fait.setVille(event.ville());
        fait.setFraisLivraison(event.fraisLivraison());
        fait.setDevise(event.devise());
        fait.setOccurredAt(event.horodatage() == null
                ? LocalDateTime.now()
                : LocalDateTime.ofInstant(event.horodatage(), ZoneOffset.UTC));
        return fait;
    }

    private static UUID parseUuid(String valeur) {
        try {
            return valeur == null ? null : UUID.fromString(valeur);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
