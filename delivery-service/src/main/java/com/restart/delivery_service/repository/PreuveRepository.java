package com.restart.delivery_service.repository;

import com.restart.delivery_service.entities.Preuve;
import com.restart.delivery_service.enums.TypePreuve;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface PreuveRepository extends ReactiveCrudRepository<Preuve, UUID> {

    Flux<Preuve> findByDeliveryId(UUID deliveryId);

    Mono<Preuve> findByDeliveryIdAndType(UUID deliveryId, TypePreuve type);

    /** Incrémente le compteur de tentatives (plafond anti-forçage). */
    @Modifying
    @Query("UPDATE preuve SET tentatives = tentatives + 1, updated_at = CURRENT_TIMESTAMP WHERE id = :id")
    Mono<Integer> incrementerTentatives(UUID id);

    /**
     * RÉSERVE une tentative AVANT la comparaison du code : incrémente le
     * compteur en une écriture atomique, SEULEMENT s'il reste sous le plafond et
     * que la preuve n'est pas déjà validée.
     *
     * <h3>Pourquoi réserver avant, et non compter après un échec</h3>
     *
     * Compter après coup, dans une méthode transactionnelle qui lève ensuite une
     * erreur, voit son incrément ANNULÉ par le rollback — le plafond ne compte
     * jamais, et le forçage devient illimité. Réserver d'abord engage le compteur
     * indépendamment du verdict : un code faux laisse la tentative consommée. La
     * condition {@code tentatives < :max} tranche aussi la concurrence (deux
     * essais simultanés ne dépassent pas le plafond).
     *
     * @return 1 si une tentative a pu être réservée, 0 si le plafond est atteint
     *         ou la preuve déjà validée (verrouillée).
     */
    @Modifying
    @Query("""
            UPDATE preuve
               SET tentatives = tentatives + 1, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND tentatives < :max AND validee = FALSE
            """)
    Mono<Integer> reserverTentative(UUID id, int max);

    /** Marque la preuve validée (remise constatée). */
    @Modifying
    @Query("""
            UPDATE preuve
               SET validee = TRUE, validee_le = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND validee = FALSE
            """)
    Mono<Integer> marquerValidee(UUID id);
}
