package com.restart.market_service.service;

import com.restart.market_service.dto.request.DecisionRequest;
import com.restart.market_service.dto.response.AvisResponse;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.DocumentBoutiqueResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.enums.StatutBoutique;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La moderation : rien n'est publie sans decision.
 *
 * <p>Trois files, un seul mecanisme. Les boutiques parce qu'un dossier
 * administratif se verifie, les produits parce qu'ils portent un prix et des
 * photos sous le nom de la plateforme, les avis parce qu'ils sont du texte
 * libre publie sous le nom d'une boutique qui ne l'a pas ecrit.
 */
public interface IModerationService {

    Flux<BoutiqueResponse> boutiquesAModerer(int page, int taille);

    /**
     * La liste d'administration des boutiques, tous statuts par defaut.
     *
     * @param statut restreint a un statut, ou {@code null} pour tous
     * @param q      recherche sur nom/RCCM/NIF/ville, ou {@code null}
     */
    Flux<BoutiqueResponse> boutiquesPourAdmin(StatutBoutique statut, String q, boolean recent,
                                              int page, int taille);

    /**
     * Les pieces justificatives d'une boutique, avec leur lien signe de
     * previsualisation (media-service). Pour l'examen du dossier par l'admin.
     */
    Flux<DocumentBoutiqueResponse> documentsDeLaBoutique(UUID boutiqueId);

    /**
     * Supprime DEFINITIVEMENT une boutique : ses articles, ses variantes, ses
     * photos, ses caracteristiques et ses pieces partent en cascade (FK
     * {@code ON DELETE CASCADE}). Les commandes passees gardent leur copie figee.
     * Irreversible.
     */
    Mono<Void> supprimerBoutique(String moderateurId, UUID boutiqueId);

    /**
     * Supprime DEFINITIVEMENT un article (modérateur). Photos, variantes,
     * caractéristiques, points-clés et mouvements de stock partent en cascade.
     */
    Mono<Void> supprimerProduit(String moderateurId, UUID produitId);

    Mono<BoutiqueResponse> deciderBoutique(String moderateurId, UUID boutiqueId,
                                           DecisionRequest decision);

    Flux<ProduitResponse> produitsAModerer(boolean recent, int page, int taille);

    /**
     * Les articles pour l'administration, filtrables par STATUT (null = tous),
     * par boutique (null = toutes) et par recherche. Permet de revoir les
     * articles APPROUVE et REJETE, pas seulement la file d'attente.
     */
    Flux<ProduitResponse> produitsPourAdmin(com.restart.market_service.enums.StatutModeration statut,
                                            String q, java.util.UUID boutiqueId,
                                            boolean recent, int page, int taille);

    Mono<ProduitResponse> deciderProduit(String moderateurId, UUID produitId,
                                         DecisionRequest decision);

    Flux<AvisResponse> avisAModerer(boolean recent, int page, int taille);

    /** Les avis filtrables par statut ({@code null} = tous), pour les revoir après décision. */
    Flux<AvisResponse> avisPourAdmin(com.restart.market_service.enums.StatutModeration statut,
                                     boolean recent, int page, int taille);

    /**
     * Corrige le commentaire d'un avis (fautes d'orthographe…) SANS le décider :
     * le statut ne change pas. On corrige, puis on approuve séparément.
     */
    Mono<AvisResponse> corrigerAvis(UUID avisId, String commentaire);

    Mono<AvisResponse> deciderAvis(String moderateurId, UUID avisId,
                                   DecisionRequest decision);
}
