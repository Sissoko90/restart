package com.restart.market_service.repository;

import com.restart.market_service.entities.MouvementStock;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * L'historique des variations de stock.
 *
 * <p>Lecture seule cote service : les lignes s'ajoutent par {@code save()}, une
 * ligne n'est jamais modifiee ni supprimee a la main (l'historique ne se
 * reecrit pas). La suppression en cascade est portee par la contrainte de la
 * table (ON DELETE CASCADE sur la variante).
 */
@Repository
public interface MouvementStockRepository extends ReactiveCrudRepository<MouvementStock, UUID> {

    @Query("""
            SELECT * FROM mouvement_stock
             WHERE variante_id = :varianteId
             ORDER BY created_at DESC
             LIMIT :taille OFFSET :decalage
            """)
    Flux<MouvementStock> parVariante(UUID varianteId, int taille, int decalage);

    Mono<Long> countByVarianteId(UUID varianteId);
}
