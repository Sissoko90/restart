package com.restart.market_service.repository;

import com.restart.market_service.entities.RechercheTerme;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

/** Les termes de recherche et leur compteur. */
public interface RechercheTermeRepository extends ReactiveCrudRepository<RechercheTerme, String> {

    /**
     * Incrémente (ou crée) le compteur d'un terme, en UNE requête (UPSERT).
     * Best-effort côté appelant : compter ne doit pas faire échouer la recherche.
     */
    @Modifying
    @Query("""
            INSERT INTO recherche_terme (terme, compteur, mis_a_jour_le)
            VALUES (:terme, 1, :maintenant)
            ON CONFLICT (terme)
            DO UPDATE SET compteur = recherche_terme.compteur + 1,
                          mis_a_jour_le = :maintenant
            """)
    Mono<Integer> incrementer(String terme, LocalDateTime maintenant);

    /** Les {@code limite} termes les plus recherchés, du plus fréquent au moins. */
    @Query("SELECT * FROM recherche_terme ORDER BY compteur DESC, mis_a_jour_le DESC LIMIT :limite")
    Flux<RechercheTerme> top(int limite);
}
