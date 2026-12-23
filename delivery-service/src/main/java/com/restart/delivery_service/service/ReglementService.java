package com.restart.delivery_service.service;

import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.ReglementLigne;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.StatutReglement;
import com.restart.delivery_service.enums.TypePrestation;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.ReglementLigneRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Le grand-livre de règlement : ce que SanKadi DOIT à un livreur / partenaire.
 *
 * <h2>On INSCRIT tout, on ne verse pas encore</h2>
 *
 * À la clôture d'une mission, on arrête le montant dû et on pose une ligne
 * {@code A_REGLER}. Le versement réel (dépôt mobile money chez la personne)
 * reste MANUEL et DIFFÉRÉ : il se fait hors de ce service, mais il sera tracé
 * ici (passage à {@code REGLE}) le jour où le rail de décaissement existera. La
 * discipline est : le système enregistre toujours, même ce que la main exécute.
 *
 * <h2>La ligne est IMMUABLE, et posée UNE SEULE FOIS</h2>
 *
 * {@code net = brut + bonus − pénalités}, arrêté à la clôture. Une correction se
 * fait par une ligne de compensation, jamais par réécriture — c'est ce qui
 * empêche un même montant d'être réglé deux fois. La pose est idempotente
 * ({@code existsByDeliveryId} + référence déterministe unique) : clôturer deux
 * fois ne crée pas deux dettes.
 *
 * <h2>Pourquoi à la CLÔTURE et non à la livraison</h2>
 *
 * La ligne de règlement naît quand la mission est close, pas à la remise : c'est
 * l'état où plus rien ne peut la faire revenir (retour, litige). Poser la dette
 * à {@code LIVREE} obligerait à la défaire en cas de retour — exactement le
 * double mouvement qu'un grand-livre immuable interdit.
 */
@Service
public class ReglementService {

    private static final Logger log = LoggerFactory.getLogger(ReglementService.class);

    private final LivraisonRepository livraisons;
    private final ReglementLigneRepository reglements;
    private final MachineDeLivraison machine;

    public ReglementService(LivraisonRepository livraisons, ReglementLigneRepository reglements,
                            MachineDeLivraison machine) {
        this.livraisons = livraisons;
        this.reglements = reglements;
        this.machine = machine;
    }

    /**
     * Clôt une mission livrée et pose sa ligne de règlement, en UNE transaction.
     * La transition {@code LIVREE→CLOTUREE} (verrou optimiste) interdit toute
     * double clôture concurrente ; la pose de la ligne est en plus idempotente.
     */
    @Transactional
    public Mono<Livraison> cloturer(UUID deliveryId, String parQui, RoleDeTransition role) {
        return livraisons.findById(deliveryId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.CLOTUREE,
                        parQui, role, "Mission close"))
                .flatMap(close -> poserSiAbsente(close).thenReturn(close));
    }

    /**
     * Pose la ligne de règlement si elle n'existe pas déjà pour cette mission.
     * Idempotent : un second appel (rejeu, balayage) ne crée pas de doublon.
     * Appelable à {@code LIVREE} ou {@code CLOTUREE}.
     */
    public Mono<ReglementLigne> poserSiAbsente(Livraison mission) {
        return reglements.existsByDeliveryId(mission.getId())
                .flatMap(existe -> {
                    if (Boolean.TRUE.equals(existe)) {
                        return Mono.empty();
                    }
                    return reglements.save(construire(mission))
                            .doOnNext(l -> log.info(
                                    "Règlement posé pour la mission {} : {} {} à régler",
                                    mission.getReferenceUnique(), l.getMontantNet(), l.getDevise()));
                });
    }

    private ReglementLigne construire(Livraison mission) {
        long brut = mission.getRemunerationPartenaire() == null ? 0L
                : mission.getRemunerationPartenaire();
        long bonus = 0L;       // aucun mécanisme de bonus pour l'instant
        long penalites = 0L;   // aucune pénalité validée pour l'instant
        long net = brut + bonus - penalites;

        ReglementLigne ligne = new ReglementLigne();
        ligne.setDeliveryId(mission.getId());
        // Bénéficiaire : le partenaire s'il s'agit d'une prestation gérée, sinon
        // le livreur de flotte interne.
        boolean partenaire = mission.getTypePrestation() == TypePrestation.PARTNER_MANAGED
                && mission.getPartenaireId() != null;
        ligne.setBeneficiaireType(partenaire ? "PARTENAIRE" : "LIVREUR");
        ligne.setLivreurId(partenaire ? null : mission.getLivreurId());
        ligne.setPartenaireId(partenaire ? mission.getPartenaireId() : null);
        ligne.setMontantBrut(brut);
        ligne.setMontantBonus(bonus);
        ligne.setMontantPenalites(penalites);
        ligne.setMontantNet(net);
        ligne.setDevise(mission.getDevise() == null ? "XOF" : mission.getDevise());
        ligne.setStatut(StatutReglement.A_REGLER);
        // Référence DÉTERMINISTE (une par mission) : double garde d'unicité en base
        // par-dessus existsByDeliveryId, pour que deux poses ne fassent jamais deux dettes.
        ligne.setReference("REG-" + mission.getReferenceUnique());
        ligne.preparerAvantEcriture();
        // Aucun setId : l'identifiant est produit par la base (voir BaseEntity).
        return ligne;
    }
}
