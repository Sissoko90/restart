package com.restart.order_service.service;

import com.restart.order_service.dto.request.AjoutAuPanierRequest;
import com.restart.order_service.dto.response.PanierResponse;
import com.restart.order_service.security.PorteeDeLAcheteur;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Le panier de l'acheteur courant. */
public interface IPanierService {

    /**
     * Le panier, enrichi des prix et de la disponibilite du jour.
     *
     * <p>Rend un panier VIDE et non une erreur si l'acheteur n'en a pas :
     * demander son panier quand on n'en a pas n'est pas une faute, et un 404
     * obligerait chaque client a traiter ce cas a part.
     */
    Mono<PanierResponse> afficher(PorteeDeLAcheteur portee);

    /** Ajoute un article, ou augmente sa quantite si la variante y est deja. */
    Mono<PanierResponse> ajouter(PorteeDeLAcheteur portee, AjoutAuPanierRequest demande);

    /**
     * Fixe la quantite d'une ligne. Une quantite nulle retire la ligne.
     *
     * <p>Fixer plutot qu'incrementer : un client qui rejoue sa requete apres un
     * delai reseau doublerait la quantite avec un incrementeur, et c'est
     * precisement ce qui arrive sur un reseau mobile.
     */
    Mono<PanierResponse> fixerQuantite(PorteeDeLAcheteur portee, UUID ligneId, int quantite);

    /** Vide le panier sans le fermer : l'acheteur continue avec le meme panier. */
    Mono<PanierResponse> vider(PorteeDeLAcheteur portee);

    /**
     * Applique un code promo au panier. Le code est valide contre le panier
     * courant : un code inconnu, expire, desactive, sous le minimum ou sans
     * article concerne est REFUSE avec un motif lisible, et rien n'est pose.
     */
    Mono<PanierResponse> appliquerCode(PorteeDeLAcheteur portee, String code);

    /** Retire le code promo du panier. Sans effet s'il n'y en avait pas. */
    Mono<PanierResponse> retirerCode(PorteeDeLAcheteur portee);
}
