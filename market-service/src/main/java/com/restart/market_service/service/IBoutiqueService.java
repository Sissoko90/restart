package com.restart.market_service.service;

import com.restart.market_service.dto.request.CreationBoutiqueRequest;
import com.restart.market_service.dto.request.ImagesBoutiqueRequest;
import com.restart.market_service.dto.request.PieceJustificativeRequest;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.PageResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Le cycle de vie d'une boutique, du depot du dossier a sa vitrine. */
public interface IBoutiqueService {

    /**
     * Ouvre une boutique pour le compte courant.
     *
     * <p>Le pays est lu chez user-service, jamais dans la demande. Un compte
     * qui en a deja une recoit un refus explique plutot qu'une violation de
     * contrainte.
     */
    Mono<BoutiqueResponse> ouvrir(String authUserId, CreationBoutiqueRequest demande);

    /** La boutique du compte courant, quel que soit son etat. */
    Mono<BoutiqueResponse> mienne(String authUserId);

    /**
     * Met a jour la boutique du compte courant.
     *
     * <p>Modifier le RCCM ou le NIF d'une boutique approuvee la RENVOIE en
     * moderation : ce sont les pieces sur lesquelles la validation a porte.
     */
    Mono<BoutiqueResponse> modifier(String authUserId, CreationBoutiqueRequest demande);

    /**
     * Met à jour les SEULES images (logo, couverture), sans toucher au reste du
     * dossier ni redemander une description. Persiste l'image dès son dépôt.
     */
    Mono<BoutiqueResponse> mettreAJourImages(String authUserId, ImagesBoutiqueRequest demande);

    /** Identite de vitrine (histoire, reseaux, video) : immediate, sans re-moderation. */
    Mono<BoutiqueResponse> mettreAJourVitrine(String authUserId,
            com.restart.market_service.dto.request.VitrineBoutiqueRequest demande);

    /**
     * Position de la boutique (origine des livraisons) : immediate, SANS
     * re-moderation. Le vendeur pose son repere sur une carte ; le calcul de
     * frais par distance s'en sert comme point de depart.
     */
    Mono<BoutiqueResponse> mettreAJourPosition(String authUserId,
            com.restart.market_service.dto.request.PositionBoutiqueRequest demande);

    /** Remplace la galerie d'affiches de la boutique (etat complet, ordonne). */
    Mono<BoutiqueResponse> mettreAJourGalerie(String authUserId,
            com.restart.market_service.dto.request.GalerieBoutiqueRequest demande);

    /** Rattache une piece au dossier. Renvoie la boutique en moderation. */
    Mono<Void> rattacherUnePiece(String authUserId, PieceJustificativeRequest demande);

    /** La vitrine d'une boutique approuvee, sans son dossier administratif. */
    Mono<BoutiqueResponse> vitrine(UUID boutiqueId);

    /**
     * La liste publique des boutiques approuvees, paginee et sans leur dossier
     * administratif. Meme portee qu'une vitrine : un visiteur ne voit que les
     * boutiques APPROUVEE.
     */
    Mono<PageResponse<BoutiqueResponse>> lesBoutiques(int page, int taille);

    /** La file de moderation. */
    Flux<BoutiqueResponse> aModerer(int page, int taille);
}
