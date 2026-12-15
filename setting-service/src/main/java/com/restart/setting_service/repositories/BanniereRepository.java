package com.restart.setting_service.repositories;

import com.restart.setting_service.entities.Banniere;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.UUID;

/** Les bannières promotionnelles. */
public interface BanniereRepository extends ReactiveCrudRepository<Banniere, UUID> {

    /**
     * Les bannières à AFFICHER maintenant : actives et dans leur fenêtre, triées
     * par ordre puis par date. C'est ce que lit l'endpoint public ; le site les
     * fait tourner une à une.
     */
    @Query("""
            SELECT * FROM banniere
             WHERE actif = TRUE
               AND (debut IS NULL OR debut <= :maintenant)
               AND (fin IS NULL OR fin > :maintenant)
             ORDER BY ordre ASC, created_at DESC
            """)
    Flux<Banniere> aAfficher(LocalDateTime maintenant);

    /** Toutes les bannières, pour l'administration (quel que soit leur état). */
    @Query("SELECT * FROM banniere ORDER BY ordre ASC, created_at DESC")
    Flux<Banniere> toutes();
}
