package com.restart.setting_service.service;

import com.restart.setting_service.dto.request.AfficheRequest;
import com.restart.setting_service.dto.response.AfficheResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les affiches de l'accueil : lecture publique (carrousel) et gestion admin. */
public interface IAfficheService {

    /** Les affiches a afficher MAINTENANT (actives, dans leur fenetre), triees. */
    Flux<AfficheResponse> aAfficher();

    /** Toutes les affiches, pour l'administration. */
    Flux<AfficheResponse> toutes();

    Mono<AfficheResponse> creer(AfficheRequest demande);

    Mono<AfficheResponse> modifier(UUID id, AfficheRequest demande);

    Mono<Void> supprimer(UUID id);
}
