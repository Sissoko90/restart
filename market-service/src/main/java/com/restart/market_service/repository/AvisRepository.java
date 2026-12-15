package com.restart.market_service.repository;

import com.restart.market_service.entities.Avis;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les avis clients, moderes avant publication. */
@Repository
public interface AvisRepository extends ReactiveCrudRepository<Avis, UUID> {

    /** Les avis PUBLIES d'un produit. */
    @Query("SELECT * FROM avis WHERE produit_id = :produitId "
            + "AND statut_moderation = 'APPROUVE' "
            + "ORDER BY created_at DESC LIMIT :limite OFFSET :decalage")
    Flux<Avis> publiesPourProduit(UUID produitId, int limite, int decalage);

    /**
     * L'avis d'une personne sur un produit, quel que soit son etat.
     *
     * <p>Sert a rendre son propre avis a son auteur — y compris en attente ou
     * rejete. Un avis qui disparait apres envoi se reecrit, et la contrainte
     * d'unicite le refuse alors sans expliquer pourquoi.
     */
    Mono<Avis> findByProduitIdAndAuthUserId(UUID produitId, String authUserId);

    @Query("SELECT * FROM avis WHERE statut_moderation = 'EN_ATTENTE' "
            + "ORDER BY CASE WHEN :recent THEN created_at END DESC, "
            + "         CASE WHEN NOT :recent THEN created_at END ASC "
            + "LIMIT :limite OFFSET :decalage")
    Flux<Avis> aModerer(boolean recent, int limite, int decalage);

    /**
     * Les avis, FILTRABLES par statut (null = tous).
     *
     * <p>Comme pour les articles : sans ce filtre, un avis approuve ou rejete
     * « disparait » apres decision, et le moderateur ne peut plus le revoir.
     *
     * @param statut le nom de l'enum {@link com.restart.market_service.enums.StatutModeration}, ou {@code null}
     */
    @Query("SELECT * FROM avis "
            + "WHERE (:statut IS NULL OR statut_moderation = :statut) "
            + "ORDER BY CASE WHEN :recent THEN created_at END DESC, "
            + "         CASE WHEN NOT :recent THEN created_at END ASC "
            + "LIMIT :limite OFFSET :decalage")
    Flux<Avis> pourAdmin(String statut, boolean recent, int limite, int decalage);

    /** Tous les avis d'une personne : pour l'effacement RGPD. */
    Flux<Avis> findByAuthUserId(String authUserId);

    /** Le nombre d'avis en attente, pour la metrique de file. */
    @Query("SELECT COUNT(*) FROM avis WHERE statut_moderation = 'EN_ATTENTE'")
    Mono<Long> compterAModerer();
}
