package com.restart.geo_service.repository;

import com.restart.geo_service.entities.Adresse;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface AdresseRepository extends ReactiveCrudRepository<Adresse, String> {

    Flux<Adresse> findByAuthUserIdOrderByCreatedAtDesc(String authUserId);

    /**
     * Fetch SCOPÉ au propriétaire : on ne charge jamais une adresse par id seul.
     * Une adresse qui n'est pas à l'appelant est introuvable (→ 404), jamais
     * « trouvée mais refusée » (403, qui confirmerait son existence).
     */
    Mono<Adresse> findByIdAndAuthUserId(String id, String authUserId);

    /**
     * Retire le drapeau « par défaut » de TOUTES les adresses de la personne.
     * {@code @Modifying} est OBLIGATOIRE : sans lui, Spring Data traite la
     * requête comme une sélection et n'émet aucun UPDATE (silencieusement sans
     * effet). On l'appelle avant de poser l'unique nouvelle adresse par défaut.
     */
    @Modifying
    @Query("UPDATE adresse SET par_defaut = false WHERE auth_user_id = :authUserId")
    Mono<Long> retirerLesDefauts(String authUserId);

    /** Suppression SCOPÉE au propriétaire. Rend le nombre de lignes retirées (0 → 404). */
    @Modifying
    @Query("DELETE FROM adresse WHERE id = :id AND auth_user_id = :authUserId")
    Mono<Long> supprimerPourProprietaire(String id, String authUserId);

    /**
     * Efface TOUT le carnet d'adresses d'une personne (effacement RGPD).
     *
     * <p>Suppression, non anonymisation : une adresse est de la donnée
     * personnelle pure (destinataire, téléphone, ligne, repère, coordonnées
     * exactes), sans valeur comptable à conserver — rien ne justifie d'en garder
     * une ligne opacifiée. {@code @Modifying} obligatoire (sinon aucun DELETE
     * n'est émis). Rend le nombre de lignes supprimées, pour le registre de
     * preuve RGPD ({@code recordsErased}).
     */
    @Modifying
    @Query("DELETE FROM adresse WHERE auth_user_id = :authUserId")
    Mono<Long> supprimerToutesPour(String authUserId);
}
