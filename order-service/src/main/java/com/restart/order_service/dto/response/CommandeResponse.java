package com.restart.order_service.dto.response;

import com.restart.order_service.enums.StatutCommande;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Une commande, rendue a qui a le droit de la voir.
 *
 * <h2>La commission n'est PAS rendue a l'acheteur</h2>
 *
 * {@code commissionMontant} et {@code montantDuALaBoutique} sont nuls pour un
 * acheteur, renseignes pour la boutique et pour l'administration. Ce que
 * Sankadi prend sur une vente est une affaire entre Sankadi et la boutique :
 * l'acheteur paie {@code montantArticles} et n'a pas a connaitre la
 * repartition.
 *
 * <p>C'est le service qui masque ces deux champs, pas le client. Compter sur le
 * client pour ne pas afficher un champ qu'on lui envoie n'est pas une
 * protection.
 *
 * <h2>L'adresse de livraison n'est PAS masquee</h2>
 *
 * Elle est rendue aux trois lecteurs possibles, et chacun en a besoin :
 * l'acheteur verifie ou part son colis, la boutique l'expedie, Sankadi arbitre
 * un litige de livraison.
 *
 * <p>Il n'y a pas de quatrieme lecteur : chaque chemin qui rend un
 * {@code CommandeResponse} est deja borne a l'acheteur ({@code auth_user_id}),
 * a la boutique ({@code boutique_id}) ou a {@code ROLE_ADMIN}. Une boutique ne
 * voit donc jamais l'adresse d'une commande passee chez une autre.
 *
 * <p>C'est pourquoi le masquage n'ajouterait rien ici — contrairement a la
 * commission, qui a un lecteur legitime de MOINS que les chemins qui la
 * portent.
 */
public record CommandeResponse(
        UUID id,
        String numero,
        StatutCommande statut,
        UUID boutiqueId,
        String pays,
        long montantArticles,
        /** La remise d'un code promo, figee. 0 si aucun code. Visible a l'acheteur. */
        long montantRemise,
        /**
         * Le frais de livraison facture, fige a la creation. Calcule cote
         * serveur par geo-service ; 0 pour les commandes anterieures a cette
         * facturation. Visible a l'acheteur, qui le paie.
         */
        long fraisLivraison,
        /**
         * Ce que l'acheteur paie reellement :
         * {@code montantArticles - montantRemise + fraisLivraison}.
         */
        long montantAPayer,
        /** Le code promo applique, ou nul. */
        String codePromo,
        Long commissionMontant,
        Long montantDuALaBoutique,
        String devise,
        LocalDateTime aPayerJusquAu,
        LocalDateTime payeeLe,
        LocalDateTime expedieeLe,
        LocalDateTime livreeLe,
        LocalDateTime retourPossibleJusquAu,
        LocalDateTime clotureeLe,
        String motifAnnulation,
        LocalDateTime creeeLe,

        /* ------------------------------------------------------------------
           L'ADRESSE DE LIVRAISON, telle qu'elle etait AU MOMENT DE LA COMMANDE.

           Ce n'est pas l'adresse courante du profil, et l'ecart est voulu : un
           litige de livraison se tranche sur l'adresse du jour de la commande.
           L'ecran ne doit donc jamais la remplacer par celle du profil.
           ------------------------------------------------------------------ */
        String livraisonDestinataire,
        String livraisonTelephone,
        String livraisonAdresse,
        String livraisonVille,
        String livraisonCodePostal,
        /** La DESTINATION du colis, distincte de {@code pays} (celui de l'acheteur). */
        String livraisonPays,
        String livraisonInstructions,

        List<LigneCommandeResponse> lignes) {
}
