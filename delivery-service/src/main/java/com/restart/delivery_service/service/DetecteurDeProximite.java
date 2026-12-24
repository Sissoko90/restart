package com.restart.delivery_service.service;

import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.util.Distance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Prévient l'acheteur quand le livreur APPROCHE de la destination.
 *
 * <h2>Un événement dérivé de la position, pas une transition</h2>
 *
 * « Le livreur est proche » ne correspond à aucun état de la machine : c'est une
 * distance qui passe sous un seuil. La détection vit donc ICI, dans la boucle
 * d'ingestion des positions, et non dans {@code MachineDeLivraison}. À chaque
 * relevé accepté, on mesure la distance à vol d'oiseau ({@link Distance}, calcul
 * local sans appel à geo) ; sous le seuil, on annonce — UNE seule fois.
 *
 * <h2>Annoncer une fois, pas à chaque relevé</h2>
 *
 * Sans garde, chaque position relevée dans le rayon rejouerait l'annonce
 * (plusieurs par minute). Un drapeau Redis posé en SET NX ({@link
 * SuiviService#marquerProche}) ne laisse passer que le PREMIER franchissement :
 * les suivants le trouvent déjà posé et se taisent. Le drapeau expire avec son
 * TTL, de sorte qu'il ne survit pas à la mission.
 *
 * <h2>Best-effort</h2>
 *
 * Comme les jalons, cette annonce ne doit jamais faire échouer l'enregistrement
 * de position qui l'a déclenchée : toute erreur (Redis, bus) est journalée et
 * avalée.
 */
@Component
public class DetecteurDeProximite {

    private static final Logger log = LoggerFactory.getLogger(DetecteurDeProximite.class);

    private final SuiviService suivi;
    private final NotificationDeJalon jalons;
    private final double seuilMetres;
    private final Duration ttlDrapeau;

    public DetecteurDeProximite(SuiviService suivi, NotificationDeJalon jalons,
                                @Value("${delivery.suivi.proche-metres:800}") double seuilMetres,
                                @Value("${delivery.suivi.proche-ttl-minutes:60}") long ttlMinutes) {
        this.suivi = suivi;
        this.jalons = jalons;
        this.seuilMetres = seuilMetres;
        this.ttlDrapeau = Duration.ofMinutes(ttlMinutes);
    }

    /**
     * Évalue la proximité d'une position relevée et, au premier franchissement du
     * seuil, annonce « livreur proche ». Ne fait rien si la destination n'a pas de
     * coordonnées, si le livreur est encore loin, ou si l'annonce a déjà été faite.
     */
    public Mono<Void> evaluer(Livraison mission, double lat, double lng) {
        Double destLat = mission.getDestLatitude();
        Double destLng = mission.getDestLongitude();
        if (destLat == null || destLng == null) {
            return Mono.empty();
        }
        if (Distance.haversineMetres(lat, lng, destLat, destLng) > seuilMetres) {
            return Mono.empty();
        }
        return suivi.marquerProche(mission.getId(), ttlDrapeau)
                .flatMap(premiere -> Boolean.TRUE.equals(premiere)
                        ? jalons.annoncerProximite(mission)
                        : Mono.empty())
                .onErrorResume(e -> {
                    log.warn("Détection de proximité échouée pour {} : {}",
                            mission.getId(), e.getClass().getSimpleName());
                    return Mono.empty();
                });
    }
}
