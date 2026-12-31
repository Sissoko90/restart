package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * La VALIDATION ADMINISTRATIVE de la flotte enregistrée par les partenaires.
 *
 * <p>Un livreur (par invitation) ou un véhicule créé côté PARTENAIRE démarre
 * {@code EN_ATTENTE} et ne roule pas (gardé hors dispatch). L'admin contrôle les
 * pièces téléversées puis VALIDE (la ressource devient dispatchable si par
 * ailleurs active) ou REJETTE avec un motif rendu au partenaire, qui corrige et
 * resoumet. L'identité de l'admin vient TOUJOURS du jeton (jamais du corps) ; on
 * la trace ({@code valide_par}/{@code valide_le}).
 *
 * <h2>L'approbation est liée à la révision consultée</h2>
 *
 * Valider/rejeter portent la RÉVISION vue par l'admin ({@code revisionVue} =
 * l'{@code updatedAt} de la fiche affichée). L'UPDATE n'aboutit que si la fiche
 * est toujours {@code EN_ATTENTE} ET inchangée depuis ({@code updated_at =
 * revisionVue}) : un partenaire ne peut pas remplacer les pièces / l'identité
 * pendant la revue pour faire approuver du contenu jamais vu (TOCTOU). Zéro ligne
 * touchée = introuvable, anonymisé, déjà traité, ou MODIFIÉ entre-temps → 409,
 * l'admin recharge et revérifie.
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

    public Mono<LivreurDetail> validerLivreur(UUID id, String admin, LocalDateTime revisionVue) {
        return livreurs.validerLivreur(id, admin, revisionVue)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirLivreur(id)
                        : Mono.error(revisionObsolete()));
    }

    public Mono<LivreurDetail> rejeterLivreur(UUID id, String admin, String motif,
                                              LocalDateTime revisionVue) {
        return livreurs.rejeterLivreur(id, admin, motif, revisionVue)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirLivreur(id)
                        : Mono.error(revisionObsolete()));
    }

    // ------------------------------------------------------------------
    // Véhicules
    // ------------------------------------------------------------------

    public Flux<Vehicule> vehiculesEnAttente() {
        return vehicules.enAttenteDeValidation().map(FleetService::versVehicule);
    }

    public Mono<Vehicule> validerVehicule(UUID id, String admin, LocalDateTime revisionVue) {
        return vehicules.validerVehicule(id, admin, revisionVue)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirVehicule(id)
                        : Mono.error(revisionObsolete()));
    }

    public Mono<Vehicule> rejeterVehicule(UUID id, String admin, String motif,
                                          LocalDateTime revisionVue) {
        return vehicules.rejeterVehicule(id, admin, motif, revisionVue)
                .flatMap(lignes -> lignes > 0
                        ? flotte.voirVehicule(id)
                        : Mono.error(revisionObsolete()));
    }

    /**
     * Zéro ligne touchée par la validation/le rejet : la fiche est introuvable,
     * anonymisée, déjà traitée, ou a CHANGÉ depuis la consultation de l'admin. On
     * ne distingue pas (ne pas révéler l'existence) : 409 qui invite à recharger —
     * l'admin revérifie la version courante avant de décider.
     */
    private DeliveryException revisionObsolete() {
        return DeliveryException.conflit(
                "La fiche a changé depuis votre consultation ou n'est plus en attente — "
                        + "rechargez et revérifiez");
    }
}
