package com.restart.setting_service.repositories;

import com.restart.setting_service.entities.Affiche;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.UUID;

/** Les affiches de l'accueil. */
public interface AfficheRepository extends ReactiveCrudRepository<Affiche, UUID> {

    /**
     * Les affiches a AFFICHER maintenant : actives et dans leur fenetre, triees
     * par ordre puis par date. C'est ce que lit l'endpoint public ; le carrousel
     * les fait tourner une a une.
     */
    @Query("""
            SELECT * FROM affiche
             WHERE actif = TRUE
               AND (debut IS NULL OR debut <= :maintenant)
               AND (fin IS NULL OR fin > :maintenant)
             ORDER BY ordre ASC, created_at DESC
            """)
    Flux<Affiche> aAfficher(LocalDateTime maintenant);

    /** Toutes les affiches, pour l'administration (quel que soit leur etat). */
    @Query("SELECT * FROM affiche ORDER BY ordre ASC, created_at DESC")
    Flux<Affiche> toutes();
}
