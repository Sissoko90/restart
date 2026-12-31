package com.restart.auth_service.repository;

import com.restart.auth_service.entities.OAuthClient;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public interface OAuthClientRepository extends ReactiveCrudRepository<OAuthClient, String> {

    /**
     * Client ACTIF portant cet identifiant.
     *
     * <p>Le filtre {@code actif} est dans la requête, pas en aval : un client
     * désactivé ne doit pas même être chargé, pour qu'aucune branche n'oublie
     * de le vérifier. {@code client_id} étant unique, le résultat est au plus un.
     *
     * <p>{@code actif} est un booléen, non un énuméré : la requête dérivée est
     * donc sûre côté R2DBC (le piège « Cannot encode » ne concerne que les
     * énumérés).
     */
    Mono<OAuthClient> findByClientIdAndActifIsTrue(String clientId);

    /**
     * Client portant cet identifiant, actif ou non.
     *
     * <p>Utilisé par l'amorce ({@code OAuthDemoClientSeeder}) pour n'insérer le
     * client démo que s'il est absent : contrairement à la délivrance de jeton,
     * l'amorce ne doit pas recréer un client désactivé à la main.
     */
    Mono<OAuthClient> findByClientId(String clientId);
}
