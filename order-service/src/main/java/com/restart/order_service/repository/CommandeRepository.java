package com.restart.order_service.repository;

import com.restart.order_service.entities.Commande;
import com.restart.order_service.enums.StatutCommande;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

@Repository
public interface CommandeRepository extends ReactiveCrudRepository<Commande, UUID> {

    Flux<Commande> findByAuthUserIdOrderByCreatedAtDesc(String authUserId);

    Flux<Commande> findByBoutiqueIdOrderByCreatedAtDesc(UUID boutiqueId);

    Mono<Commande> findByNumero(String numero);

    /**
     * La transition d'etat, en UNE instruction conditionnelle.
     *
     * <p>Le {@code WHERE statut = :attendu} est le verrou optimiste : deux
     * appels concurrents qui veulent faire avancer la meme commande se
     * presentent avec le meme etat attendu, et un seul le trouve encore. Le
     * second recoit zero ligne modifiee, et l'appelant sait que l'etat a change
     * sous lui.
     *
     * <p>Lire l'etat, verifier en Java, puis ecrire laisserait une fenetre
     * entre la lecture et l'ecriture. Sur une commande, cette fenetre suffit a
     * expedier deux fois ou a rembourser deux fois.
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
     * @return le nombre de lignes modifiees : 1 si la transition a eu lieu,
     *         0 si l'etat attendu n'etait plus celui de la ligne
     */
    @Modifying
    @Query("""
            UPDATE commande
               SET statut = :vers,
                   updated_at = CURRENT_TIMESTAMP,
                   payee_le = CASE WHEN :vers NOT IN ('A_PAYER', 'ANNULEE')
                                   THEN COALESCE(payee_le, CURRENT_TIMESTAMP) ELSE payee_le END,
                   expediee_le = CASE WHEN :vers = 'EXPEDIEE'
                                   THEN COALESCE(expediee_le, CURRENT_TIMESTAMP) ELSE expediee_le END,
                   livree_le = CASE WHEN :vers = 'LIVREE'
                                   THEN COALESCE(livree_le, CURRENT_TIMESTAMP) ELSE livree_le END,
                   cloturee_le = CASE WHEN :vers = 'CLOTUREE'
                                   THEN COALESCE(cloturee_le, CURRENT_TIMESTAMP) ELSE cloturee_le END,
                   retour_possible_jusqu_au = CASE WHEN :vers = 'LIVREE'
                                   THEN COALESCE(retour_possible_jusqu_au,
                                                 CURRENT_TIMESTAMP + make_interval(days => :joursRetour))
                                   ELSE retour_possible_jusqu_au END
             WHERE id = :id AND statut = :attendu
            """)
    Mono<Integer> changerStatut(UUID id, StatutCommande attendu, StatutCommande vers, int joursRetour);

    /** Les commandes impayees dont l'echeance est passee. Le stock doit etre rendu. */
    @Query("""
            SELECT * FROM commande
             WHERE statut = 'A_PAYER' AND a_payer_jusqu_au < :maintenant
             ORDER BY a_payer_jusqu_au
             LIMIT :plafond
            """)
    Flux<Commande> impayeesEchues(LocalDateTime maintenant, int plafond);

    /** Les commandes livrees dont la fenetre de retour est passee. A cloturer. */
    @Query("""
            SELECT * FROM commande
             WHERE statut = 'LIVREE' AND retour_possible_jusqu_au < :maintenant
             ORDER BY retour_possible_jusqu_au
             LIMIT :plafond
            """)
    Flux<Commande> aCloturer(LocalDateTime maintenant, int plafond);

    @Query("SELECT COUNT(*) FROM commande WHERE statut = :statut")
    Mono<Long> compterParStatut(StatutCommande statut);

    /**
     * Anonymise les PII de LIVRAISON des commandes d'un sujet, sans toucher aux
     * données comptables (montant, commission, dates, statut). La commande, pièce
     * à conserver, demeure ; mais le destinataire, son téléphone, l'adresse et le
     * point GPS ne doivent pas survivre à l'effacement de l'identité.
     *
     * <p>Les colonnes {@code livraison_destinataire/telephone/adresse} sont NOT
     * NULL avec une contrainte {@code length(trim) > 0} : on ne peut donc pas les
     * vider, on y pose une sentinelle non nominative ({@code [efface]}). Les
     * colonnes nullables (instructions, code_postal, commune, quartier, latitude,
     * longitude) passent à NULL. {@code ville} et {@code pays} restent :
     * grossiers, non nominatifs, et utiles aux statistiques
     * géographiques/comptables.
     *
     * @return le nombre de commandes anonymisées (pour le registre de preuve)
     */
    @Modifying
    @Query("""
            UPDATE commande
               SET livraison_destinataire = '[efface]',
                   livraison_telephone    = '[efface]',
                   livraison_adresse      = '[efface]',
                   livraison_instructions = NULL,
                   livraison_code_postal  = NULL,
                   livraison_commune      = NULL,
                   livraison_quartier     = NULL,
                   livraison_latitude     = NULL,
                   livraison_longitude    = NULL,
                   updated_at = CURRENT_TIMESTAMP
             WHERE auth_user_id = :subjectId
            """)
    Mono<Integer> anonymiserLivraisonPour(String subjectId);

    /**
     * Combien de commandes REMISEES d'un meme passage en caisse sont encore
     * actives (non annulees). Sert a ne restituer l'usage d'un code promo qu'au
     * moment ou la DERNIERE commande remisee du passage est annulee : la
     * commande que l'on vient d'annuler est deja passee en ANNULEE en base, donc
     * exclue par {@code statut <> 'ANNULEE'}. Un resultat de 0 signifie qu'il
     * n'en reste aucune autre : c'etait la derniere, on peut restituer.
     */
    @Query("""
            SELECT COUNT(*) FROM commande
             WHERE passage_id = :passageId
               AND code_promo IS NOT NULL
               AND statut <> 'ANNULEE'
            """)
    Mono<Long> compterRemiseesActivesDuPassage(UUID passageId);
}
