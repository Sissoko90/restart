package com.restart.setting_service.repositories;

import com.restart.setting_service.entities.HeroImage;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;

import java.util.UUID;

/** Les images du hero par défaut. */
public interface HeroImageRepository extends ReactiveCrudRepository<HeroImage, UUID> {

    /** Les images ACTIVES, triées par ordre puis date : ce que le site fait tourner. */
    @Query("SELECT * FROM hero_image WHERE actif = TRUE ORDER BY ordre ASC, created_at DESC")
    Flux<HeroImage> actives();

    /** Toutes les images, pour l'administration (quel que soit leur état). */
    @Query("SELECT * FROM hero_image ORDER BY ordre ASC, created_at DESC")
    Flux<HeroImage> toutes();
}
