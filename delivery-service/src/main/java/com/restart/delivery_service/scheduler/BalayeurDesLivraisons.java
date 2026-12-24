package com.restart.delivery_service.scheduler;

import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.service.ReglementService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

/**
 * Clôt les missions livrées dont le délai est écoulé, et pose leur règlement.
 *
 * <h2>C'est le passage qui rend une mission PAYABLE</h2>
 *
 * La clôture arrête le montant dû ({@code reglement_ligne} à {@code A_REGLER}).
 * S'il s'arrêtait sans bruit, le service répondrait normalement, les livraisons
 * se feraient, et AUCUN livreur / partenaire ne serait jamais réglé — exactement
 * le défaut qu'order-service documente pour ses propres clôtures.
 *
 * <h2>Un délai après la livraison</h2>
 *
 * On ne clôt pas à la seconde où le colis est remis : un court délai laisse la
 * place à un retour ou à un litige avant de figer la dette. Le délai est
 * configurable ({@code delivery.cloture.apres-livraison-minutes}).
 *
 * <h2>Erreurs absorbées PAR MISSION</h2>
 *
 * Une mission qui résiste ne doit pas empêcher de clôturer les suivantes — sinon
 * « une mission bloquée » devient « plus aucun règlement posé ».
 */
@Component
public class BalayeurDesLivraisons {

    private static final Logger log = LoggerFactory.getLogger(BalayeurDesLivraisons.class);
    private static final String AUTEUR = "balayeur";

    private final LivraisonRepository livraisons;
    private final ReglementService reglements;
    private final long delaiMinutes;
    private final int plafond;

    public BalayeurDesLivraisons(LivraisonRepository livraisons, ReglementService reglements,
                                 @Value("${delivery.cloture.apres-livraison-minutes:60}") long delaiMinutes,
                                 @Value("${delivery.cloture.plafond:200}") int plafond) {
        this.livraisons = livraisons;
        this.reglements = reglements;
        this.delaiMinutes = delaiMinutes;
        this.plafond = plafond;
    }

    @Scheduled(fixedDelayString = "${delivery.cloture.balayage-ms:3600000}",
            initialDelayString = "${delivery.cloture.balayage-ms:3600000}")
    public void cloturerLesLivrees() {
        LocalDateTime seuil = LocalDateTime.now().minusMinutes(delaiMinutes);
        livraisons.aCloturer(seuil, plafond)
                .concatMap(mission -> reglements.cloturer(
                                mission.getId(), AUTEUR, RoleDeTransition.SYSTEME)
                        .onErrorResume(erreur -> {
                            log.warn("Clôture impossible pour {} : {}",
                                    mission.getReferenceUnique(), erreur.getMessage());
                            return Mono.empty();
                        }))
                .count()
                .subscribe(
                        closes -> {
                            if (closes > 0) {
                                log.info("Balayage des clôtures : {} mission(s) close(s)", closes);
                            }
                        },
                        erreur -> log.error("Balayage des clôtures interrompu", erreur));
    }
}
