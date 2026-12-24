package com.restart.market_service.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Un refus de ce service, avec son statut.
 *
 * <h2>Le motif n'est PAS rendu a l'appelant</h2>
 *
 * {@code GlobalExceptionHandler} rend le libelle du statut, jamais
 * {@code getReason()} : un message interne nomme des classes, des tables,
 * parfois un identifiant. Le motif reel va au journal.
 *
 * <p>L'exception est {@link RefusExplique}, pour les motifs REDIGES a
 * l'intention de celui qui a fait la demande.
 */
public class MarketException extends ResponseStatusException {

    public MarketException(HttpStatus statut, String motif) {
        super(statut, motif);
    }

    /**
     * Introuvable — ou refuse, et c'est le meme code.
     *
     * <h3>404 et jamais 403, et ce n'est pas de la pudeur</h3>
     *
     * Un produit reserve aux professionnels ne doit pas etre distinguable d'un
     * produit inexistant. Un 403 confirmerait que la reference existe, et une
     * reference confirmee se revend — c'est la regle que ce depot applique
     * deja sur quotas-service et setting-service.
     */
    public static MarketException introuvable() {
        return new MarketException(HttpStatus.NOT_FOUND, "Ressource introuvable ou hors portee");
    }

    /** La dependance interrogee n'a pas repondu. Compte par le disjoncteur. */
    public static MarketException dependanceIndisponible(String laquelle) {
        return new MarketException(HttpStatus.SERVICE_UNAVAILABLE,
                "Dependance indisponible : " + laquelle);
    }

    /**
     * Stock insuffisant, ou variante desactivee.
     *
     * <h3>409 et non 404</h3>
     *
     * Contrairement a {@link #introuvable()}, il n'y a rien a cacher ici :
     * l'acheteur a VU l'article — il l'avait mis dans son panier — et la portee
     * de visibilite a deja ete verifiee avant d'arriver la. Lui rendre un 404
     * le laisserait croire que l'article a disparu du catalogue, alors qu'il
     * suffit d'attendre un reapprovisionnement.
     *
     * <h3>Ce n'est pas une panne</h3>
     *
     * Un conflit de stock est une reponse normale d'une place de marche, pas un
     * incident. {@code DisjoncteurSortantConfig} ne compte pas les 4xx comme
     * une indisponibilite : une rafale d'articles epuises ne doit pas ouvrir le
     * disjoncteur et couper l'acces a un service parfaitement sain.
     */
    public static MarketException stockInsuffisant(java.util.UUID varianteId) {
        return new MarketException(HttpStatus.CONFLICT,
                "Stock insuffisant ou variante inactive : " + varianteId);
    }

    /**
     * Un professionnel commande SOUS la quantite minimale de gros, et cet
     * article ne lui est ouvert QU'en gros (pas de detail dans son pays). Un
     * 409 et non un 404 : l'article existe et lui est destine, c'est la
     * quantite qui ne convient pas — un message sur lequel l'acheteur peut agir.
     */
    public static MarketException quantiteMiniGros(java.util.UUID varianteId, int mini) {
        return new MarketException(HttpStatus.CONFLICT,
                "Quantite minimale de gros non atteinte (" + mini + ") : " + varianteId);
    }
}
