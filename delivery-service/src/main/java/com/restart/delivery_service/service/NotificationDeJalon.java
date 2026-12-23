package com.restart.delivery_service.service;

import com.restart.commons.notification.CanalDeNotification;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.delivery_service.client.ClientNotification;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.StatutLivraison;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Les notifications de JALON vers l'acheteur : « colis recupere », « livre »,
 * « tentative echouee ». Emises au fil des transitions de la mission.
 *
 * <h2>Une correspondance etat -> message, en un seul endroit</h2>
 *
 * {@code MachineDeLivraison} applique toutes les transitions ; elle appelle ici
 * APRES chaque transition reussie. Ce composant tranche s'il y a un jalon a
 * annoncer et compose la demande. La machine n'a donc pas a connaitre les
 * gabarits, et la regle « quel etat notifie quoi » ne se disperse pas dans les
 * services qui declenchent les transitions.
 *
 * <h2>« En route » n'est PAS un jalon ici</h2>
 *
 * Le passage {@code EN_LIVRAISON} emet deja l'OTP de remise ({@code livraison.otp},
 * via {@code PreuveService}), qui EST l'annonce « votre livreur est en route ».
 * Le redoubler d'un second message ferait deux notifications pour le meme
 * instant. {@code EN_LIVRAISON} n'a donc pas de gabarit de jalon.
 *
 * <h2>Canaux et discipline</h2>
 *
 * IN_APP (la boite de reception) + PUSH (FCM, pour atteindre l'acheteur hors
 * ligne), en urgence NORMALE : un jalon de progression informe, il ne reveille
 * pas comme une alerte de securite. L'envoi est best-effort ({@link
 * ClientNotification} avale toute erreur) : une notification ne doit jamais
 * faire echouer la transition qui l'a declenchee.
 */
@Component
public class NotificationDeJalon {

    private static final String EMETTEUR = "delivery-service";

    private final ClientNotification notifications;

    public NotificationDeJalon(ClientNotification notifications) {
        this.notifications = notifications;
    }

    /**
     * Annonce le jalon correspondant a l'etat atteint, s'il y en a un. Sans
     * gabarit pour cet etat, ou sans acheteur a joindre, ne fait rien.
     */
    public Mono<Void> surTransition(StatutLivraison vers, Livraison mission) {
        return publier(modelePour(vers), mission);
    }

    /**
     * Annonce que le livreur APPROCHE de la destination. Declenche par la
     * detection de proximite (hors machine a etats : ce n'est pas une transition
     * d'etat mais un evenement derive de la position).
     */
    public Mono<Void> annoncerProximite(Livraison mission) {
        return publier("livraison.proche", mission);
    }

    /**
     * Publie une notification de livraison vers l'acheteur : IN_APP + PUSH (FCM),
     * urgence NORMALE, best-effort. Sans gabarit, ou sans acheteur a joindre, ne
     * fait rien. Point commun des jalons et de l'annonce de proximite : memes
     * canaux, memes variables, un seul endroit qui compose la demande.
     */
    private Mono<Void> publier(String modele, Livraison mission) {
        if (modele == null || mission.getAuthUserId() == null) {
            return Mono.empty();
        }

        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("reference", mission.getReferenceUnique());
        // commandeId rend le clic profond (/suivi/{commandeId}) ; nullable tant
        // qu'une livraison hors-commande est envisagee, d'ou la garde.
        if (mission.getCommandeId() != null) {
            variables.put("commandeId", mission.getCommandeId().toString());
        }

        DemandeDeNotification demande = new DemandeDeNotification(
                UUID.randomUUID(), mission.getAuthUserId(),
                List.of(CanalDeNotification.IN_APP, CanalDeNotification.PUSH),
                modele, variables, DemandeDeNotification.Urgence.NORMALE,
                EMETTEUR, null, Instant.now());

        return notifications.publier(demande);
    }

    /** Le gabarit annonce a l'acheteur pour l'etat atteint, ou {@code null}. */
    private static String modelePour(StatutLivraison vers) {
        return switch (vers) {
            case COLLECTEE -> "livraison.collectee";
            case LIVREE -> "livraison.livree";
            case ECHOUEE -> "livraison.echouee";
            default -> null;
        };
    }
}
