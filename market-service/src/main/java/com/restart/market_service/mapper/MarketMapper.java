package com.restart.market_service.mapper;

import com.restart.market_service.dto.response.AvisResponse;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.CaracteristiqueResponse;
import com.restart.market_service.dto.response.CategorieResponse;
import com.restart.market_service.dto.response.MouvementStockResponse;
import com.restart.market_service.dto.response.PointCleResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.dto.response.VarianteResponse;
import com.restart.market_service.entities.Avis;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.entities.Categorie;
import com.restart.market_service.entities.MouvementStock;
import com.restart.market_service.entities.Produit;
import com.restart.market_service.entities.ProduitCaracteristique;
import com.restart.market_service.entities.ProduitPointCle;
import com.restart.market_service.entities.ProduitVariante;

import java.util.List;

/**
 * Entites vers reponses.
 *
 * <h2>Des fonctions PURES, et aucun appel</h2>
 *
 * Pas de lecture en base, pas d'appel sortant, pas de journal. Ce depot a deja
 * paye un mapper qui bloquait sur chaque reponse : appele une fois par element
 * d'une page, il transformait un ecran de liste en autant d'allers-retours.
 *
 * <p>Ce qui demande un appel — les URL signees des photos — est resolu par le
 * service AVANT, en un seul lot pour toute la page, et passe ici en parametre.
 */
public final class MarketMapper {

    private MarketMapper() {
    }

    public static BoutiqueResponse versReponse(Boutique boutique) {
        return new BoutiqueResponse(
                boutique.getId(), boutique.getAuthUserId(), boutique.getNom(), boutique.getDescription(),
                boutique.getRccm(), boutique.getNif(), boutique.getPays(),
                boutique.getVille(), boutique.getAdresse(), boutique.getTelephone(),
                boutique.getEmail(), boutique.getLogoDocumentId(), boutique.getCouvertureDocumentId(),
                // logoUrl / couvertureUrl : poses apres coup par ImagesBoutique.signer
                // (un appel a media-service), le mapper ne connait que l'identifiant.
                null, null,
                // Identite de vitrine. La galerie est vide ici : le service la
                // charge et la signe pour la vitrine d'UNE boutique.
                boutique.getHistoire(), boutique.getSiteWeb(), boutique.getFacebook(),
                boutique.getInstagram(), boutique.getWhatsapp(), boutique.getVideoUrl(),
                java.util.List.of(),
                boutique.getStatut(), boutique.getMotifDecision(),
                boutique.getConditionsVersion(), boutique.getConditionsAccepteesLe(),
                boutique.getCreatedAt(),
                boutique.getLatitude(), boutique.getLongitude());
    }

    public static ProduitResponse versReponse(Produit produit, String nomDeLaBoutique,
                                              List<String> photos,
                                              List<VarianteResponse> variantes,
                                              List<CaracteristiqueResponse> caracteristiques,
                                              List<PointCleResponse> pointsCles) {
        return new ProduitResponse(
                produit.getId(), produit.getBoutiqueId(), nomDeLaBoutique,
                produit.getCategorieId(),
                produit.getNom(), produit.getDescription(),
                produit.getPrix(), produit.getDevise(), produit.getPays(),
                produit.getAccessibleParticulier(), produit.getAccessiblePro(),
                produit.getStatutModeration(),
                produit.getMotifDecision(), produit.getActif(),
                produit.getNoteMoyenne(), produit.getNombreAvis(),
                photos == null ? List.of() : photos,
                variantes == null ? List.of() : variantes,
                caracteristiques == null ? List.of() : caracteristiques,
                pointsCles == null ? List.of() : pointsCles,
                produit.getCreatedAt());
    }

    /**
     * {@code voitGros} SCOPE les champs de gros : un particulier ne doit pas
     * lire le prix de gros ni la quantite minimale — c'est un terme commercial
     * B2B. On les efface (null) sauf pour qui a droit au gros : un
     * professionnel sur un article ouvert au gros, un administrateur, ou le
     * proprietaire de la boutique. Le prix de DETAIL reste toujours visible.
     *
     * <p>Masquer cote client ne suffirait pas : l'API ne doit pas emettre ce
     * que l'appelant n'a pas le droit de voir.
     */
    public static VarianteResponse versReponse(ProduitVariante variante, boolean voitGros) {
        return new VarianteResponse(variante.getId(), variante.getSku(),
                variante.getCouleur(), variante.getTaille(), variante.getPrix(),
                // Le prix barre (promo) est PUBLIC, comme le prix de detail : pas de scope.
                variante.getAncienPrix(),
                voitGros ? variante.getPrixGros() : null,
                voitGros ? variante.getQuantiteMiniGros() : null,
                variante.getStock(), variante.getSeuilAlerteStock(), variante.getActif());
    }

    public static CaracteristiqueResponse versReponse(ProduitCaracteristique c) {
        return new CaracteristiqueResponse(c.getCle(), c.getValeur(), c.getPosition());
    }

    public static PointCleResponse versReponse(ProduitPointCle p) {
        return new PointCleResponse(p.getTexte(), p.getPosition());
    }

    public static MouvementStockResponse versReponse(MouvementStock m) {
        return new MouvementStockResponse(m.getType(), m.getQuantite(),
                m.getStockAvant(), m.getStockApres(), m.getMotif(), m.getCreatedAt());
    }

    public static CategorieResponse versReponse(Categorie categorie) {
        return new CategorieResponse(categorie.getId(), categorie.getParentId(),
                categorie.getNom(), categorie.getSlug(), categorie.getPosition(),
                categorie.getActif(), categorie.getIcone(), categorie.getCouleur(),
                categorie.getImageDocumentId(), null);
    }

    public static AvisResponse versReponse(Avis avis) {
        return new AvisResponse(avis.getId(), avis.getProduitId(),
                libelleDAuteur(avis.getAuthUserId()), avis.getNote(),
                avis.getCommentaire(), avis.getStatutModeration(),
                avis.getMotifDecision(), avis.getCreatedAt());
    }

    /**
     * Un libelle stable, jamais l'identifiant.
     *
     * <h3>Pourquoi pas le {@code sub} du porteur</h3>
     *
     * Il relierait chaque avis au compte qui l'a ecrit, sur une page publique.
     * Deux avis du meme auteur restent reconnaissables entre eux — ce qui est
     * utile pour reperer une campagne — sans que personne puisse remonter au
     * compte.
     *
     * <p>Tronque aux extremites et non au debut : deux identifiants partageant
     * leurs premiers caracteres, ce qui arrive avec des UUID engendres en
     * sequence, donneraient sinon le meme libelle.
     */
    static String libelleDAuteur(String authUserId) {
        if (authUserId == null || authUserId.isBlank()) {
            return "anonyme";
        }
        String propre = authUserId.trim();
        if (propre.length() <= 6) {
            return propre;
        }
        return propre.substring(0, 2) + "…" + propre.substring(propre.length() - 2);
    }
}
