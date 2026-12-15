package com.restart.setting_service.service;

import com.restart.setting_service.dto.request.HeroImageRequest;
import com.restart.setting_service.dto.response.HeroImageResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les images du hero par défaut : lecture publique (rotation) et gestion admin. */
public interface IHeroImageService {

    /** Les images ACTIVES, triées : ce que le hero par défaut fait tourner. */
    Flux<HeroImageResponse> actives();

    /** Toutes les images, pour l'administration. */
    Flux<HeroImageResponse> toutes();

    Mono<HeroImageResponse> creer(HeroImageRequest demande);

    Mono<HeroImageResponse> modifier(UUID id, HeroImageRequest demande);

    Mono<Void> supprimer(UUID id);
}
