package com.restart.order_service.repository;

import com.restart.order_service.entities.Retour;
import com.restart.order_service.enums.StatutRetour;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface RetourRepository extends ReactiveCrudRepository<Retour, UUID> {

    Flux<Retour> findByCommandeIdOrderByCreatedAtDesc(UUID commandeId);

    /**
     * Le retour ouvert d'une commande, s'il y en a un.
     *
     * <p>Au plus un : l'index unique partiel
     * {@code retour_un_seul_ouvert_par_commande} le garantit. Sans lui, un
     * acheteur ouvre dix demandes sur la meme commande et noie la file
     * d'arbitrage de Sankadi.
     */
    @Query("""
            SELECT * FROM retour
             WHERE commande_id = :commandeId
               AND statut IN ('DEMANDE', 'ACCEPTE', 'RECU')
            """)
    Mono<Retour> ouvertDe(UUID commandeId);

    /**
     * Les dossiers de retour OUVERTS, les plus anciens d'abord.
     *
     * <h3>Le defaut que cette requete ferme</h3>
     *
     * {@code enAttenteDArbitrage} ne rendait que les {@code DEMANDE}, et c'est
     * la SEULE lecture de retours qu'un administrateur puisse appeler :
     * {@code mesRetours} filtre sur l'acheteur, et il n'existe aucune autre
     * route. Un retour accepte quittait donc la console pour toujours.
     *
     * <p>Consequence, relevee par l'inventaire des routes du 2026-11-16 :
     * {@code POST /{id}/recu} et {@code POST /{id}/rembourse} n'etaient
     * joignables que par quelqu'un qui connaissait deja l'UUID du retour,
     * c'est-a-dire par personne. Le stock de tout retour accepte restait
     * perdu pour la boutique, et aucun acheteur n'etait jamais rembourse.
     *
     * <p>Les trois etats ouverts sont ceux de {@link #ouvertDe} : la file de
     * travail est exactement l'ensemble des dossiers qui attendent un geste.
     * Les deux etats terminaux — {@code REFUSE} et {@code REMBOURSE} — n'y
     * sont pas : un dossier clos n'attend rien.
     *
     * <h3>Et ce n'est plus un balayage de table</h3>
     *
     * La version precedente faisait {@code findAll()} puis filtrait en
     * memoire. Elle chargeait donc l'historique entier des retours pour en
     * afficher trois, et le cout croissait indefiniment sans que rien ne le
     * signale.
     */
    @Query("""
            SELECT * FROM retour
             WHERE statut IN ('DEMANDE', 'ACCEPTE', 'RECU')
             ORDER BY created_at
            """)
    Flux<Retour> dossiersOuverts();

    /**
     * Meme verrou optimiste que pour la commande. Voir CommandeRepository.
     *
     * <h3>{@code @Modifying} N'EST PAS DECORATIF.</h3>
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
     */
    @Modifying
    @Query("""
            UPDATE retour
               SET statut = :vers, updated_at = CURRENT_TIMESTAMP
             WHERE id = :id AND statut = :attendu
            """)
    Mono<Integer> changerStatut(UUID id, StatutRetour attendu, StatutRetour vers);

    @Query("SELECT COUNT(*) FROM retour WHERE statut = 'DEMANDE'")
    Mono<Long> compterEnAttenteDArbitrage();

    /**
     * Les retours des commandes d'UNE boutique, les plus recents d'abord.
     *
     * <p>Un retour ne porte pas la boutique : il porte {@code commande_id}, et
     * c'est la commande qui porte {@code boutique_id} (une commande = une seule
     * boutique). La jointure est donc le SEUL moyen de rattacher un retour a sa
     * boutique. La boutique n'a aucun pouvoir d'arbitrage : cette requete lui
     * donne la VISIBILITE sur les dossiers qui la concernent, rien de plus.
     */
    @Query("""
            SELECT r.* FROM retour r
              JOIN commande c ON r.commande_id = c.id
             WHERE c.boutique_id = :boutiqueId
             ORDER BY r.created_at DESC
            """)
    Flux<Retour> retoursDeLaBoutique(UUID boutiqueId);
}
