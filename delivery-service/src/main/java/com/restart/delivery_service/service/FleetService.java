package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.FleetRequests.LivreurUpdate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeCreate;
import com.restart.delivery_service.dto.request.FleetRequests.VehiculeUpdate;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.FleetResponses.Vehicule;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La gestion de flotte (admin) : enregistrer, modifier, (dés)activer les livreurs
 * et les véhicules de SanKadi.
 *
 * <h2>On DÉSACTIVE, on ne supprime pas</h2>
 *
 * Un livreur et un véhicule sont référencés par des missions et des lignes de
 * règlement — des écritures à conserver. Les effacer casserait des références et
 * de l'historique comptable. « Retirer de la flotte » se fait donc par
 * {@code actif = FALSE} : le candidat sort du dispatch ({@code candidats} filtre
 * {@code actif = TRUE}) sans qu'aucune trace ne disparaisse. Même choix que la
 * boutique suspendue plutôt que supprimée, et que l'anonymisation RGPD.
 *
 * <h2>Le compte est l'autorité d'identité, pas delivery</h2>
 *
 * Créer un livreur RATTACHE un compte auth existant ({@code authUserId}) : son
 * unicité est gardée ici (409 si le compte est déjà livreur) ET par l'index
 * unique en base — deux créations concurrentes ne produisent pas deux livreurs
 * pour un même compte.
 */
@Service
public class FleetService {

    private static final int TAILLE_MAX = 200;

    private final LivreurRepository livreurs;
    private final VehiculeRepository vehicules;

    public FleetService(LivreurRepository livreurs, VehiculeRepository vehicules) {
        this.livreurs = livreurs;
        this.vehicules = vehicules;
    }

    // ------------------------------------------------------------------
    // Livreurs
    // ------------------------------------------------------------------

    /** La flotte, paginée. {@code actif} filtre l'activité quand il est fourni. */
    public Flux<LivreurDetail> listerLivreurs(Boolean actif, int page, int taille) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), borneTaille(taille));
        Flux<Livreur> source = (actif == null)
                ? livreurs.findAllByOrderByCreatedAtDesc(pageable)
                : livreurs.findByActifOrderByCreatedAtDesc(actif, pageable);
        return source.map(FleetService::versLivreurDetail);
    }

    public Mono<LivreurDetail> voirLivreur(UUID id) {
        return livreurs.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(FleetService::versLivreurDetail);
    }

    /** Enregistre un livreur en rattachant un compte auth. 409 si déjà rattaché. */
    @Transactional
    public Mono<LivreurDetail> creerLivreur(LivreurCreate req) {
        return livreurs.existsByAuthUserId(req.authUserId())
                .flatMap(existe -> Boolean.TRUE.equals(existe)
                        ? Mono.<Livreur>error(DeliveryException.conflit("Ce compte est déjà un livreur"))
                        : Mono.defer(() -> {
                            Livreur l = new Livreur();
                            l.setAuthUserId(req.authUserId());
                            l.setNom(req.nom());
                            l.setTelephone(req.telephone());
                            l.setActif(true);
                            l.setTypePrestation(req.typePrestation());
                            l.setPartenaireId(req.partenaireId());
                            l.setZoneBaseId(req.zoneBaseId());
                            l.setCapaciteMax(req.capaciteMax());
                            l.setChargeCourante(0);
                            l.setVehiculeId(req.vehiculeId());
                            l.preparerAvantEcriture();
                            return livreurs.save(l);
                        }))
                // Course concurrente : l'index unique tranche la seconde insertion.
                .onErrorResume(DataIntegrityViolationException.class, e ->
                        Mono.error(DeliveryException.conflit("Ce compte est déjà un livreur")))
                .map(FleetService::versLivreurDetail);
    }

    /** Modifie un livreur. Ne touche NI au compte, NI à la charge (gérée par le dispatch). */
    @Transactional
    public Mono<LivreurDetail> modifierLivreur(UUID id, LivreurUpdate req) {
        return livreurs.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(l -> {
                    l.setNom(req.nom());
                    l.setTelephone(req.telephone());
                    l.setTypePrestation(req.typePrestation());
                    l.setPartenaireId(req.partenaireId());
                    l.setZoneBaseId(req.zoneBaseId());
                    l.setCapaciteMax(req.capaciteMax());
                    l.setVehiculeId(req.vehiculeId());
                    l.preparerAvantEcriture();
                    return livreurs.save(l);
                })
                .map(FleetService::versLivreurDetail);
    }

    /** Active ou désactive un livreur (un inactif n'est plus candidat au dispatch). */
    @Transactional
    public Mono<LivreurDetail> definirActifLivreur(UUID id, boolean actif) {
        return livreurs.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(l -> {
                    l.setActif(actif);
                    l.preparerAvantEcriture();
                    return livreurs.save(l);
                })
                .map(FleetService::versLivreurDetail);
    }

    // ------------------------------------------------------------------
    // Véhicules
    // ------------------------------------------------------------------

    /** Les véhicules, paginés. {@code livreurId} restreint à un livreur quand fourni. */
    public Flux<Vehicule> listerVehicules(UUID livreurId, int page, int taille) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), borneTaille(taille));
        Flux<com.restart.delivery_service.entities.Vehicule> source = (livreurId == null)
                ? vehicules.findAllByOrderByCreatedAtDesc(pageable)
                : vehicules.findByLivreurIdOrderByCreatedAtDesc(livreurId, pageable);
        return source.map(FleetService::versVehicule);
    }

    public Mono<Vehicule> voirVehicule(UUID id) {
        return vehicules.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .map(FleetService::versVehicule);
    }

    @Transactional
    public Mono<Vehicule> creerVehicule(VehiculeCreate req) {
        com.restart.delivery_service.entities.Vehicule v = new com.restart.delivery_service.entities.Vehicule();
        v.setType(req.type());
        v.setImmatriculation(req.immatriculation());
        v.setCapacitePoidsGrammes(req.capacitePoidsGrammes());
        v.setLivreurId(req.livreurId());
        v.setPartenaireId(req.partenaireId());
        v.setActif(true);
        v.preparerAvantEcriture();
        return vehicules.save(v).map(FleetService::versVehicule);
    }

    @Transactional
    public Mono<Vehicule> modifierVehicule(UUID id, VehiculeUpdate req) {
        return vehicules.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(v -> {
                    v.setType(req.type());
                    v.setImmatriculation(req.immatriculation());
                    v.setCapacitePoidsGrammes(req.capacitePoidsGrammes());
                    v.setLivreurId(req.livreurId());
                    v.preparerAvantEcriture();
                    return vehicules.save(v);
                })
                .map(FleetService::versVehicule);
    }

    @Transactional
    public Mono<Vehicule> definirActifVehicule(UUID id, boolean actif) {
        return vehicules.findById(id)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(v -> {
                    v.setActif(actif);
                    v.preparerAvantEcriture();
                    return vehicules.save(v);
                })
                .map(FleetService::versVehicule);
    }

    // ------------------------------------------------------------------
    // Utilitaires & projections
    // ------------------------------------------------------------------

    private static int borneTaille(int taille) {
        return Math.max(1, Math.min(TAILLE_MAX, taille));
    }

    private static LivreurDetail versLivreurDetail(Livreur l) {
        return new LivreurDetail(
                l.getId(), l.getAuthUserId(), l.getNom(), l.getTelephone(),
                !Boolean.FALSE.equals(l.getActif()),
                l.getTypePrestation() == null ? null : l.getTypePrestation().name(),
                l.getPartenaireId(), l.getZoneBaseId(), l.getCapaciteMax(),
                l.getChargeCourante() == null ? 0 : l.getChargeCourante(),
                l.getVehiculeId(), l.getCreatedAt(), l.getUpdatedAt());
    }

    private static Vehicule versVehicule(com.restart.delivery_service.entities.Vehicule v) {
        return new Vehicule(
                v.getId(), v.getLivreurId(), v.getPartenaireId(), v.getType(),
                v.getImmatriculation(), v.getCapacitePoidsGrammes(),
                !Boolean.FALSE.equals(v.getActif()),
                v.getCreatedAt(), v.getUpdatedAt());
    }
}
