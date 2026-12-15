package com.restart.order_service.repository;

import com.restart.order_service.entities.PromoCode;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

/** Les codes promo. */
public interface PromoCodeRepository extends ReactiveCrudRepository<PromoCode, UUID> {

    /** Par code (deja normalise en MAJUSCULES par l'appelant). */
    Mono<PromoCode> findByCode(String code);

    /**
     * Incremente le compteur d'usage SI le plafond n'est pas atteint, en UNE
     * requete atomique. Rend le nombre de lignes touchees : 0 signifie « plafond
     * atteint » (ou code disparu) — l'appelant NE doit alors pas honorer la
     * remise. Une lecture-puis-ecriture perdrait des increments concurrents et
     * laisserait depasser le plafond.
     */
    @Modifying
    @Query("""
            UPDATE promo_code
               SET usage_count = usage_count + 1,
                   updated_at  = now()
             WHERE id = :id
               AND (usage_max IS NULL OR usage_count < usage_max)
            """)
    Mono<Integer> incrementerUsage(UUID id);

    /**
     * Les codes affichables a l'accueil : approuves, visibles, actifs et dans
     * leur fenetre. Du plus recent au plus ancien.
     */
    @Query("""
            SELECT * FROM promo_code
             WHERE visible_accueil = TRUE
               AND actif = TRUE
               AND statut = 'APPROUVE'
               AND (debut IS NULL OR debut <= :maintenant)
               AND (fin   IS NULL OR fin   >  :maintenant)
             ORDER BY created_at DESC
            """)
    Flux<PromoCode> affichablesALAccueil(LocalDateTime maintenant);

    /** Tous les codes, du plus recent au plus ancien (console d'administration). */
    @Query("SELECT * FROM promo_code ORDER BY created_at DESC")
    Flux<PromoCode> tousRecentsDAbord();

    /** Les codes d'une boutique (ses demandes), du plus recent au plus ancien. */
    @Query("SELECT * FROM promo_code WHERE boutique_id = :boutiqueId ORDER BY created_at DESC")
    Flux<PromoCode> boutiqueCodesRecents(UUID boutiqueId);
}
