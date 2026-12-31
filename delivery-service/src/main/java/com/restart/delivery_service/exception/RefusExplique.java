package com.restart.delivery_service.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Un refus dont le motif a été RÉDIGÉ pour celui qui a fait la demande.
 *
 * <p>{@code GlobalExceptionHandler} ne peut pas deviner si un motif a été écrit
 * pour l'appelant ou recopié d'une cause interne. Le type tranche : ce qui passe
 * par {@code RefusExplique} rend son motif ; tout autre {@code ResponseStatusException}
 * est traité comme interne et ne rend que le libellé du statut.
 *
 * <p>Le constructeur REFUSE 401, 403 et 5xx : un refus d'authentification ne doit
 * pas être distinguable par sa cause, et un 5xx porte une cause interne.
 */
public class RefusExplique extends ResponseStatusException {

    public RefusExplique(HttpStatus statut, String motifPourLAppelant) {
        super(verifier(statut), motifPourLAppelant);
    }

    private static HttpStatus verifier(HttpStatus statut) {
        if (statut == HttpStatus.UNAUTHORIZED || statut == HttpStatus.FORBIDDEN
                || statut.is5xxServerError()) {
            throw new IllegalArgumentException(
                    "RefusExplique rend son motif à l'appelant : " + statut
                            + " n'a rien à lui expliquer.");
        }
        return statut;
    }

    /** Le cas courant : la demande est mal formée, et on dit pourquoi. */
    public static RefusExplique demandeInvalide(String motif) {
        return new RefusExplique(HttpStatus.BAD_REQUEST, motif);
    }

    /** La ressource demandée n'existe pas (ou n'appartient pas à l'appelant). */
    public static RefusExplique introuvable(String motif) {
        return new RefusExplique(HttpStatus.NOT_FOUND, motif);
    }

    /**
     * La demande entre en conflit avec l'état actuel, et le motif est RÉDIGÉ pour
     * l'appelant (ex. gestion de flotte : « ce véhicule est déjà affecté »). À
     * réserver aux refus dont la cause est une règle métier dite à l'admin, jamais
     * une contrainte interne (table, index, id) qu'un 409 générique doit taire.
     */
    public static RefusExplique conflit(String motif) {
        return new RefusExplique(HttpStatus.CONFLICT, motif);
    }
}
