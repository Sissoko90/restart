package com.restart.setting_service.service;

import com.restart.setting_service.dto.request.BanniereRequest;
import com.restart.setting_service.dto.response.BanniereResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les bannières promotionnelles : lecture publique (rotation) et gestion admin. */
public interface IBanniereService {

    /** Les bannières à afficher MAINTENANT (actives, dans leur fenêtre), triées. */
    Flux<BanniereResponse> aAfficher();

    /** Toutes les bannières, pour l'administration. */
    Flux<BanniereResponse> toutes();

    Mono<BanniereResponse> creer(BanniereRequest demande);

    Mono<BanniereResponse> modifier(UUID id, BanniereRequest demande);

    Mono<Void> supprimer(UUID id);
}
