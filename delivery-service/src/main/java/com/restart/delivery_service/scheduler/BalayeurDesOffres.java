package com.restart.delivery_service.scheduler;

import com.restart.delivery_service.repository.AffectationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Clôt les offres d'affectation échues.
 *
 * <h2>Pourquoi une offre DOIT expirer</h2>
 *
 * Une offre laissée OFFERTE indéfiniment immobiliserait un livreur sur une
 * mission qu'il n'exécutera jamais, et empêcherait le dispatch de la proposer à
 * d'autres (le vivier exclut ceux déjà sollicités). Passée son échéance sans
 * réponse, elle devient {@code EXPIREE} : la mission — qui est restée
 * {@code PRETE_RETRAIT}, on ne l'avait pas affectée — redevient diffusable.
 *
 * <p>La mission n'a pas à être « remise en arrière » : offrir ne change pas son
 * statut, seule l'acceptation le fait. Ce balayage ne touche donc qu'aux offres.
 *
 * <p>{@code fixedDelayString} : le délai court APRÈS la fin du passage, pour
 * qu'un passage lent n'en déclenche pas un second en parallèle.
 */
@Component
public class BalayeurDesOffres {

    private static final Logger log = LoggerFactory.getLogger(BalayeurDesOffres.class);

    private final AffectationRepository affectations;

    public BalayeurDesOffres(AffectationRepository affectations) {
        this.affectations = affectations;
    }

    @Scheduled(fixedDelayString = "${delivery.dispatch.balayage-ms:60000}",
            initialDelayString = "${delivery.dispatch.balayage-ms:60000}")
    public void expirerLesOffresEchues() {
        affectations.expirerEchues(LocalDateTime.now())
                .subscribe(
                        expirees -> {
                            if (expirees > 0) {
                                log.info("Balayage des offres : {} offre(s) expirée(s)", expirees);
                            }
                        },
                        erreur -> log.error("Balayage des offres interrompu", erreur));
    }
}
