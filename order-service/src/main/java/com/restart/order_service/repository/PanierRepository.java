package com.restart.order_service.repository;

import com.restart.order_service.entities.Panier;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface PanierRepository extends ReactiveCrudRepository<Panier, UUID> {

    /**
     * TOUS les paniers d'un acheteur, quel que soit le statut.
     *
     * <p>Distinct de {@link #ouvertDe} : l'effacement RGPD doit emporter aussi
     * les paniers abandonnés ou validés, pas seulement celui qui est ouvert.
     */
    Flux<Panier> findByAuthUserId(String authUserId);

    /**
     * Le panier ouvert d'un acheteur, s'il en a un.
     *
     * <p>Rend au plus une ligne : l'index unique partiel
     * {@code panier_un_seul_ouvert_par_acheteur} le garantit en base, et c'est
     * la seule garantie qui tienne sous concurrence. Un simple
     * {@code findFirst} en Java laisserait deux onglets creer deux paniers.
     */
    @Query("SELECT * FROM panier WHERE auth_user_id = :acheteur AND statut = 'OUVERT'")
    Mono<Panier> ouvertDe(String acheteur);

    /**
     * Verrouille le panier pour le passage en caisse, de facon ATOMIQUE.
     *
     * <p>Le {@code WHERE statut = 'OUVERT'} est le verrou : deux
     * {@code POST /orders/commandes} concurrents lisent le meme panier OUVERT et
     * tentent tous deux ce passage. Un SEUL trouve encore l'etat OUVERT et
     * touche une ligne ; l'autre recoit zero et doit etre refuse. Sans ce
     * verrou pose AU DEPART — le panier n'etait ferme qu'APRES la reservation —
     * les deux passages reservaient le stock et creaient chacun leur jeu de
     * commandes, avec deux usages du code promo pour un seul panier.
     *
     * @return 1 si le panier etait OUVERT et vient de passer EN_COURS, 0 sinon
     */
    @Modifying
    @Query("""
            UPDATE panier
               SET statut = 'EN_COURS',
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = 'OUVERT'
            """)
    Mono<Integer> marquerEnTraitement(UUID id);

    /**
     * Rouvre un panier verrouille, quand le passage en caisse echoue APRES le
     * verrou. Sans cette compensation, le panier resterait bloque en
     * {@code EN_COURS} et l'acheteur ne pourrait plus jamais le valider.
     *
     * <p>{@code WHERE statut = 'EN_COURS'} : on ne rouvre que ce qu'on avait
     * ferme, jamais un panier deja converti par un autre chemin.
     */
    @Modifying
    @Query("""
            UPDATE panier
               SET statut = 'OUVERT',
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = 'EN_COURS'
            """)
    Mono<Integer> rouvrir(UUID id);
}
