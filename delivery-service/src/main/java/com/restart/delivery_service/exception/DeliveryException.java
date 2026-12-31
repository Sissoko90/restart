package com.restart.delivery_service.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Un refus de delivery-service, avec son statut.
 *
 * <h2>Le motif n'est PAS rendu à l'appelant</h2>
 *
 * {@code GlobalExceptionHandler} rend le libellé du statut, jamais
 * {@code getReason()} : un message interne nomme des classes, des tables, parfois
 * un identifiant. Le motif réel va au journal. Pour les motifs RÉDIGÉS à
 * l'intention de l'appelant, utiliser {@link RefusExplique}.
 */
public class DeliveryException extends ResponseStatusException {

    public DeliveryException(HttpStatus statut, String motif) {
        super(statut, motif);
    }

    /**
     * Introuvable — ou refusé, et c'est le même code.
     *
     * <h3>404 et jamais 403</h3>
     *
     * Une livraison qui n'appartient pas à l'appelant ne doit pas être
     * distinguable d'une livraison inexistante : un 403 confirmerait l'existence
     * d'une référence. Règle IDOR déjà appliquée partout sur la plateforme.
     */
    public static DeliveryException introuvable() {
        return new DeliveryException(HttpStatus.NOT_FOUND, "Ressource introuvable ou hors portée");
    }

    /**
     * La transition demandée n'est pas permise depuis l'état courant.
     *
     * <h3>409 et non 400</h3>
     *
     * La demande est bien formée ; c'est l'ÉTAT qui ne s'y prête pas, et il peut
     * avoir changé depuis que l'appelant l'a lu — il doit relire l'état, pas
     * corriger sa requête.
     */
    public static DeliveryException transitionRefusee(String de, String vers) {
        return new DeliveryException(HttpStatus.CONFLICT,
                "Transition refusée : " + de + " vers " + vers);
    }

    /** Un conflit d'état concurrent (offre déjà prise, livraison déjà affectée…). */
    public static DeliveryException conflit(String motif) {
        return new DeliveryException(HttpStatus.CONFLICT, motif);
    }

    /**
     * Le rôle exercé n'a pas le droit de demander CETTE transition.
     *
     * <h3>403 et non 404</h3>
     *
     * Distinct de {@link #introuvable()} : la mission est bien visible pour cet
     * acteur (un livreur voit sa course, un admin la sienne), mais l'ACTION
     * demandée ne lui revient pas — un livreur ne clôt pas, la boutique ne remet
     * pas. On refuse l'acte, on ne cache pas la ressource.
     */
    public static DeliveryException acteurNonAutorise(String role, String transition) {
        return new DeliveryException(HttpStatus.FORBIDDEN,
                "Acteur " + role + " non autorisé pour la transition " + transition);
    }

    /** La dépendance interrogée n'a pas répondu. Comptée par le disjoncteur. */
    public static DeliveryException dependanceIndisponible(String laquelle) {
        return new DeliveryException(HttpStatus.SERVICE_UNAVAILABLE,
                "Dépendance indisponible : " + laquelle);
    }

    /**
     * Le code de remise (OTP) saisi est incorrect.
     *
     * <h3>422 et non 409 ni 403</h3>
     *
     * La requête est bien formée et l'acteur est en droit de remettre ; c'est la
     * VALEUR saisie qui ne correspond pas. Ce n'est pas un conflit d'état (409)
     * ni un défaut de droit (403), mais une donnée non traitable. Le compteur de
     * tentatives plafonne le forçage : au-delà, la preuve se verrouille
     * ({@link #conflit(String)}).
     */
    public static DeliveryException codeInvalide() {
        return new DeliveryException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Code de remise incorrect");
    }
}
