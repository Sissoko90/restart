package com.restart.market_service.service;

import com.restart.market_service.dto.request.CreationMarqueRequest;
import com.restart.market_service.dto.request.MajMarqueRequest;
import com.restart.market_service.dto.response.MarqueResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/** Le referentiel des marques : sa consultation publique et son administration. */
public interface IMarqueService {

    /** Les marques ACTIVES, logo et banniere signes. Liste publique, ordonnee. */
    Flux<MarqueResponse> actives();

    /** Toutes les marques (actives ou non), pour l'administration. */
    Flux<MarqueResponse> toutes();

    /** La vitrine d'une marque : son identite et sa galerie signee. */
    Mono<MarqueResponse> vitrine(UUID marqueId);

    /** Cree une marque (le slug est derive du nom). */
    Mono<MarqueResponse> creer(CreationMarqueRequest demande);

    /** Met a jour une marque. Le slug ne change pas. */
    Mono<MarqueResponse> modifier(UUID marqueId, MajMarqueRequest demande);

    /** Supprime une marque (ses articles perdent leur marque, ON DELETE SET NULL). */
    Mono<Void> supprimer(UUID marqueId);

    /** Active ou masque une marque sans la supprimer. */
    Mono<MarqueResponse> definirActif(UUID marqueId, boolean actif);

    /** Remplace la galerie d'affiches (etat complet, ordonne). */
    Mono<MarqueResponse> remplacerGalerie(UUID marqueId, List<String> documentIds);
}
