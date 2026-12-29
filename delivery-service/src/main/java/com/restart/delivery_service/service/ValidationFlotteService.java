package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La VALIDATION ADMINISTRATIVE de la flotte enregistrée par les partenaires.
 *
 * <p>Un livreur (par invitation) ou un véhicule créé côté PARTENAIRE démarre
 * {@code EN_ATTENTE} et ne roule pas (gardé hors dispatch). L'admin contrôle les
 * pièces téléversées puis VALIDE (la ressource devient dispatchable si par
 * ailleurs active) ou REJETTE avec un motif rendu au partenaire, qui corrige et
 * resoumet. L'identité de l'admin vient TOUJOURS du jeton (jamais du corps) ; on
 * la trace ({@code valide_par}/{@code valide_le}). Un UPDATE qui ne touche aucune
 * ligne (ressource introuvable ou anonymisée) rend 404.
 */
@Service
public class ValidationFlotteService {

    private final LivreurRepository livreurs;
    private final VehiculeRepository vehicules;
    private final FleetService flotte;

    public ValidationFlotteService(LivreurRepository livreurs, VehiculeRepository vehicules,
                                   FleetService flotte) {
        this.livreurs = livreurs;
        this.vehicules = vehicules;
        this.flotte = flotte;
    }

    // ------------------------------------------------------------------
    // Livreurs
    // ------------------------------------------------------------------

    public Flux<LivreurDetail> livreursEnAttente() {
        return livreurs.enAttenteDeValidation().map(FleetService::versLivreurDetail);
    }

    public Mono<LivreurDetail> validerLivreur(UUID id, String admin) {
        return livreurs.validerLivreur(id, admin)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirLivreur(id)
                        : Mono.error(DeliveryException.introuvable()));
    }

    public Mono<LivreurDetail> rejeterLivreur(UUID id, String admin, String motif) {
        return livreurs.rejeterLivreur(id, admin, motif)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirLivreur(id)
                        : Mono.error(DeliveryException.introuvable()));
    }

    // ------------------------------------------------------------------
    // Véhicules
    // ------------------------------------------------------------------

    public Flux<Vehicule> vehiculesEnAttente() {
        return vehicules.enAttenteDeValidation().map(FleetService::versVehicule);
    }

    public Mono<Vehicule> validerVehicule(UUID id, String admin) {
        return vehicules.validerVehicule(id, admin)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirVehicule(id)
                        : Mono.error(DeliveryException.introuvable()));
    }

    public Mono<Vehicule> rejeterVehicule(UUID id, String admin, String motif) {
        return vehicules.rejeterVehicule(id, admin, motif)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirVehicule(id)
                        : Mono.error(DeliveryException.introuvable()));
    }
}
