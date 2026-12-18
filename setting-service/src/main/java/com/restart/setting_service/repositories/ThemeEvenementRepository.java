package com.restart.setting_service.repositories;

import com.restart.setting_service.entities.ThemeEvenement;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;

/** L'activation des thèmes/événements saisonniers. */
public interface ThemeEvenementRepository extends ReactiveCrudRepository<ThemeEvenement, String> {

    /**
     * Les thèmes ACTIFS et dans leur fenêtre, le plus récemment configuré
     * d'abord. Le service en retient UN : deux thèmes actifs à la fois est une
     * erreur d'administration, pas un cas normal.
     */
    @Query("""
            SELECT * FROM theme_evenement
             WHERE actif = TRUE
               AND (debut IS NULL OR debut <= :maintenant)
               AND (fin IS NULL OR fin > :maintenant)
             ORDER BY updated_at DESC
            """)
    Flux<ThemeEvenement> actifs(LocalDateTime maintenant);
}
