package com.restart.market_service.repository;

import com.restart.market_service.entities.ProduitVariante;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.UUID;

/** Les declinaisons d'un produit : couleur, taille, prix, stock. */
@Repository
public interface ProduitVarianteRepository extends ReactiveCrudRepository<ProduitVariante, UUID> {

    Flux<ProduitVariante> findByProduitId(UUID produitId);

    /** Toutes les declinaisons d'un lot de produits — pour la vue stock d'une boutique. */
    Flux<ProduitVariante> findByProduitIdIn(Collection<UUID> produitIds);

    Mono<Void> deleteByProduitId(UUID produitId);

    /**
     * Fixe le stock a une valeur absolue (ajustement d'inventaire par le vendeur).
     *
     * <p>Contrairement a {@link #reserver}, il n'y a pas de condition sur le
     * stock courant : le vendeur declare ce qu'il a reellement. {@code @Modifying}
     * reste indispensable (sinon la requete est traitee comme une lecture et le
     * {@code Mono} revient vide — cf. {@link #reserver}).
     *
     * @return 1 si la ligne existe, 0 sinon
     */
    @Modifying
    @Query("""
            UPDATE produit_variante
               SET stock = :valeur, updated_at = CURRENT_TIMESTAMP
             WHERE id = :varianteId
            """)
    Mono<Integer> ajusterStock(UUID varianteId, int valeur);

    /**
     * Active ou desactive une declinaison, sans toucher au reste.
     *
     * @return 1 si la ligne existe, 0 sinon
     */
    @Modifying
    @Query("""
            UPDATE produit_variante
               SET actif = :actif, updated_at = CURRENT_TIMESTAMP
             WHERE id = :varianteId
            """)
    Mono<Integer> changerActivation(UUID varianteId, boolean actif);

    /**
     * Retire du stock, si et seulement s'il y en a assez.
     *
     * <h3>La base arbitre, pas le Java</h3>
     *
     * La condition {@code stock >= :quantite} est DANS l'instruction. Lire le
     * stock, verifier en Java, puis ecrire laisserait une fenetre entre la
     * lecture et l'ecriture : deux acheteurs du dernier article y liraient tous
     * deux « stock 1 » et le prendraient tous deux. C'est le defaut le plus
     * classique d'une place de marche, et le seul moyen de l'eviter est de ne
     * jamais separer la verification de l'ecriture.
     *
     * <p>{@code actif = TRUE} est dans la meme condition : une variante
     * desactivee pendant que l'acheteur remplissait son panier ne doit pas etre
     * vendue.
     *
     * <h3>{@code @Modifying} n'est pas decoratif</h3>
     *
     * <p>Sans lui, Spring Data R2DBC traite cette requete comme une LECTURE :
     * elle est bien executee, mais aucun compte de lignes n'est emis et le
     * {@code Mono} est VIDE. Un {@code flatMap} en aval n'est alors jamais
     * appele, et la branche d'erreur est sautee.
     *
     * <p>Mesure du 2026-11-14 sur le service en marche : la reservation rendait
     * « 200 [] » sans rien journaliser, et l'appelant croyait avoir reserve.
     * {@code RequetesModifiantesAnnoteesTest} refuse desormais toute requete
     * UPDATE, INSERT ou DELETE sans cette annotation.
     *
     * @return 1 si la reservation a eu lieu, 0 si le stock etait insuffisant ou
     *         la variante inactive. Jamais d'exception : l'indisponibilite
     *         n'est pas une panne, c'est une reponse
     */
    @Modifying
    @Query("""
            UPDATE produit_variante
               SET stock = stock - :quantite, updated_at = CURRENT_TIMESTAMP
             WHERE id = :varianteId AND actif = TRUE AND stock >= :quantite
            """)
    Mono<Integer> reserver(UUID varianteId, int quantite);

    /**
     * Rend du stock : annulation d'une commande impayee, ou retour recu.
     *
     * <p>Aucune condition de plafond, et c'est voulu. Rendre ne peut pas
     * echouer : si on refusait de rendre, le stock serait definitivement perdu
     * pour la boutique. Le pire cas est un stock plus eleve que le reel, qui se
     * corrige par un inventaire ; refuser produirait une perte seche.
     *
     * <p>Pas de condition {@code actif = TRUE} non plus : une variante
     * desactivee entre-temps doit quand meme recuperer son stock, sinon la
     * reactiver la montrerait vide.
     */
    @Modifying
    @Query("""
            UPDATE produit_variante
               SET stock = stock + :quantite, updated_at = CURRENT_TIMESTAMP
             WHERE id = :varianteId
            """)
    Mono<Integer> rendre(UUID varianteId, int quantite);

    /**
     * Met une declinaison en promotion : prix courant baisse, ancien prix (barre)
     * conserve en reference. NE RENVOIE PAS en moderation — une promotion est une
     * BAISSE de prix, pas un changement de contenu a relire. L'appelant garantit
     * {@code ancien > prix} (une promo est une baisse).
     *
     * @return 1 si la ligne existe, 0 sinon
     */
    @Modifying
    @Query("""
            UPDATE produit_variante
               SET prix = :prix, ancien_prix = :ancien, updated_at = CURRENT_TIMESTAMP
             WHERE id = :varianteId
            """)
    Mono<Integer> mettrePromo(UUID varianteId, long prix, long ancien);

    /**
     * Retire la promotion : le prix courant redevient l'ancien prix barre, et la
     * reference est effacee. Ne touche pas a la moderation. Sans effet si la
     * declinaison n'etait pas en promo ({@code ancien_prix} deja nul).
     *
     * @return 1 si la ligne existe, 0 sinon
     */
    @Modifying
    @Query("""
            UPDATE produit_variante
               SET prix = COALESCE(ancien_prix, prix), ancien_prix = NULL,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = :varianteId
            """)
    Mono<Integer> retirerPromo(UUID varianteId);
}
