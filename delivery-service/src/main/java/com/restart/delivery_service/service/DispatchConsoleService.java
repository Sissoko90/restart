package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.response.DispatchLivreurResponse;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.entities.Vehicule;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple3;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * La donnée de la CARTE DE DISPATCH : TOUS les livreurs actifs avec leur statut
 * (libre / occupé), leur type de véhicule et leur dernière position.
 *
 * <h2>Un agrégat, en quatre lectures bornées</h2>
 *
 * On lit une fois les livreurs actifs, une fois les livreurs qui portent une
 * mission (pour en déduire « occupé »), une fois les véhicules référencés (pour le
 * type, qui sert au filtre moto/voiture), et une fois les positions fraîches
 * (Redis). Aucun N+1 : les jointures se font en mémoire sur des viviers d'ordre
 * de grandeur « flotte », pas sur un export.
 *
 * <h2>Lecture pure, portée vérifiée en amont</h2>
 *
 * Réservé à {@code /admin/**} (rôle imposé par {@code SecurityConfig}) ; ce service
 * ne porte aucune règle d'accès, il ne fait que composer des lectures.
 */
@Service
public class DispatchConsoleService {

    private final LivreurRepository livreurs;
    private final VehiculeRepository vehicules;
    private final LivraisonRepository livraisons;
    private final PositionLivreurService positions;

    public DispatchConsoleService(LivreurRepository livreurs, VehiculeRepository vehicules,
                                  LivraisonRepository livraisons, PositionLivreurService positions) {
        this.livreurs = livreurs;
        this.vehicules = vehicules;
        this.livraisons = livraisons;
        this.positions = positions;
    }

    /**
     * La carte des livreurs : chacun avec son statut libre/occupé, son type de
     * véhicule et sa position fraîche (nulle = hors ligne, non situé sur la carte).
     */
    public Flux<DispatchLivreurResponse> carteLivreurs() {
        return livreurs.actifsPourCarte().collectList().flatMapMany(liste -> {
            if (liste.isEmpty()) {
                return Flux.empty();
            }
            List<UUID> ids = liste.stream().map(Livreur::getId).toList();
            List<UUID> vehiculeIds = liste.stream()
                    .map(Livreur::getVehiculeId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();

            Mono<Map<UUID, Long>> missionsParLivreur = livraisons.livreursEnMission()
                    .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

            Mono<Map<UUID, String>> typeParVehicule = vehiculeIds.isEmpty()
                    ? Mono.just(Map.of())
                    : vehicules.findAllById(vehiculeIds).collectMap(Vehicule::getId, Vehicule::getType);

            Mono<Map<UUID, double[]>> positionsFraiches = positions.positionsFraiches(ids);

            return Mono.zip(missionsParLivreur, typeParVehicule, positionsFraiches)
                    .flatMapMany(agr -> Flux.fromIterable(liste)
                            .map(l -> versReponse(l, agr)));
        });
    }

    private DispatchLivreurResponse versReponse(Livreur l,
                                                Tuple3<Map<UUID, Long>, Map<UUID, String>, Map<UUID, double[]>> agr) {
        int actives = agr.getT1().getOrDefault(l.getId(), 0L).intValue();
        String vehiculeType = l.getVehiculeId() == null ? null : agr.getT2().get(l.getVehiculeId());
        double[] pos = agr.getT3().get(l.getId());
        return new DispatchLivreurResponse(
                l.getId(),
                l.getNom(),
                l.getPrenom(),
                l.getTelephone(),
                l.getTypePrestation() == null ? null : l.getTypePrestation().name(),
                l.getVehiculeId(),
                vehiculeType,
                l.getPhotoProfil(),
                actives > 0 ? "OCCUPE" : "LIBRE",
                actives,
                l.getCapaciteMax(),
                l.getChargeCourante() == null ? 0 : l.getChargeCourante(),
                pos == null ? null : pos[0],
                pos == null ? null : pos[1]);
    }
}
