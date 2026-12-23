package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.MatriceRequest;
import com.restart.geo_service.dto.request.PointRequest;
import com.restart.geo_service.dto.response.ItineraireResponse;
import com.restart.geo_service.dto.response.MatriceResponse;
import com.restart.geo_service.exception.RefusExplique;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Distance et temps de trajet, pour un couple (itinéraire) ou en lot (matrice).
 *
 * <p>Il valide l'entrée (bornes des coordonnées, taille des listes) puis délègue
 * au {@link RoutingProvider} — qui route via Valhalla ou retombe sur la ligne
 * droite. Ce service ne connaît pas le moteur : il ne voit que le port.
 *
 * <p>La validation est enveloppée dans un {@code Mono.defer} : un refus devient
 * un {@code onError} du flux (traité par {@code GlobalExceptionHandler} en 400),
 * jamais une exception jetée hors du contrat réactif.
 */
@Service
public class RoutageService {

    private final RoutingProvider routingProvider;
    private final int maxPoints;

    public RoutageService(RoutingProvider routingProvider,
                          @Value("${routage.max-points:25}") int maxPoints) {
        this.routingProvider = routingProvider;
        this.maxPoints = maxPoints;
    }

    /** Distance, temps ET tracé routier d'un point d'origine vers une destination. */
    public Mono<ItineraireResponse> itineraire(double origLat, double origLng,
                                               double destLat, double destLng) {
        return Mono.defer(() -> {
            validerCoord(origLat, origLng);
            validerCoord(destLat, destLng);
            return routingProvider.itineraire(
                            new RoutingProvider.Point(origLat, origLng),
                            new RoutingProvider.Point(destLat, destLng))
                    .map(it -> new ItineraireResponse(
                            it.distanceKm(), it.dureeMinutes(), it.source(),
                            it.geometrie().stream()
                                    .map(p -> new ItineraireResponse.Point(p.lat(), p.lng()))
                                    .toList()));
        });
    }

    /** Matrice de chaque origine vers chaque destination. */
    public Mono<MatriceResponse> matrice(MatriceRequest requete) {
        return Mono.defer(() -> {
            List<PointRequest> origines = requete == null ? null : requete.origines();
            List<PointRequest> destinations = requete == null ? null : requete.destinations();
            if (origines == null || origines.isEmpty()
                    || destinations == null || destinations.isEmpty()) {
                return Mono.error(RefusExplique.demandeInvalide(
                        "origines et destinations sont obligatoires et non vides"));
            }
            if (origines.size() > maxPoints || destinations.size() > maxPoints) {
                return Mono.error(RefusExplique.demandeInvalide(
                        "Trop de points : maximum " + maxPoints + " par liste"));
            }
            origines.forEach(p -> validerCoord(p.lat(), p.lng()));
            destinations.forEach(p -> validerCoord(p.lat(), p.lng()));

            List<RoutingProvider.Point> sources = origines.stream()
                    .map(p -> new RoutingProvider.Point(p.lat(), p.lng())).toList();
            List<RoutingProvider.Point> cibles = destinations.stream()
                    .map(p -> new RoutingProvider.Point(p.lat(), p.lng())).toList();

            return routingProvider.matrice(sources, cibles)
                    .map(grille -> versReponse(origines, destinations, grille));
        });
    }

    private static MatriceResponse versReponse(List<PointRequest> origines,
                                               List<PointRequest> destinations,
                                               List<List<RoutingProvider.Trajet>> grille) {
        List<List<MatriceResponse.Cellule>> trajets = grille.stream()
                .map(ligne -> ligne.stream()
                        .map(t -> new MatriceResponse.Cellule(
                                t.distanceKm(), t.dureeMinutes(), t.source()))
                        .toList())
                .toList();
        return new MatriceResponse(origines, destinations, trajets);
    }

    private static void validerCoord(double lat, double lng) {
        if (lat < -90 || lat > 90 || lng < -180 || lng > 180) {
            throw RefusExplique.demandeInvalide(
                    "Coordonnées hors bornes (lat ∈ [-90,90], lng ∈ [-180,180])");
        }
    }
}
