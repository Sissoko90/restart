package com.restart.setting_service.service;

import com.restart.setting_service.dto.request.CreationEvenementRequest;
import com.restart.setting_service.dto.request.JourneesRequest;
import com.restart.setting_service.dto.request.MajEvenementRequest;
import com.restart.setting_service.dto.response.EvenementResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les evenements commerciaux : lecture publique et gestion admin. */
public interface IEvenementService {

    /** Les evenements ACTIFS, sans leurs journees (liste publique). */
    Flux<EvenementResponse> actifs();

    /**
     * Le detail public d'un evenement par son slug, avec ses journees actives
     * triees (images signees). Erreur 404 si le slug est inconnu ou l'evenement
     * inactif.
     */
    Mono<EvenementResponse> parSlug(String slug);

    /** Tous les evenements, pour l'administration. */
    Flux<EvenementResponse> toutes();

    /**
     * Le detail admin d'un evenement par son id, avec TOUTES ses journees
     * (actives ET inactives) : l'ecran de gestion doit revoir exactement ce qui
     * a ete pose pour l'editer. Erreur 404 si l'id est inconnu.
     */
    Mono<EvenementResponse> parId(UUID id);

    Mono<EvenementResponse> creer(CreationEvenementRequest demande);

    Mono<EvenementResponse> modifier(UUID id, MajEvenementRequest demande);

    Mono<Void> supprimer(UUID id);

    Mono<EvenementResponse> definirActif(UUID id, boolean actif);

    /** Remplace COMPLETEMENT le calendrier ; renvoie l'evenement avec ses journees. */
    Mono<EvenementResponse> remplacerJournees(UUID id, JourneesRequest demande);
}
