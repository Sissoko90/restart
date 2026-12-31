package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.PartenaireApiCredential;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Les identifiants d'API des partenaires.
 */
@Repository
public interface PartenaireApiCredentialRepository
        extends ReactiveCrudRepository<PartenaireApiCredential, UUID> {

    /**
     * La clé ACTIVE portant cette clé publique, pour l'authentification. Une clé
     * révoquée (actif = false) ne se résout pas : elle ne peut plus authentifier.
     */
    Mono<PartenaireApiCredential> findByClePubliqueAndActifTrue(String clePublique);

    /** Les clés d'un partenaire, plus récentes d'abord (vue admin). */
    Flux<PartenaireApiCredential> findByPartenaireIdOrderByCreatedAtDesc(UUID partenaireId);

    /**
     * Révoque UNE clé d'un partenaire donné en une écriture ciblée. Gardée sur
     * {@code partenaire_id} : l'admin ne révoque que dans le périmètre annoncé,
     * et une clé d'un autre partenaire reste intouchée (0 ligne = introuvable).
     *
     * @return le nombre de lignes modifiées (0 ou 1).
     */
    @Modifying
    @Query("""
            UPDATE partenaire_api_credential
               SET actif = FALSE,
                   revoque_le = COALESCE(revoque_le, CURRENT_TIMESTAMP),
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id
               AND partenaire_id = :partenaireId
               AND actif = TRUE
            """)
    Mono<Integer> revoquer(UUID id, UUID partenaireId);
}
