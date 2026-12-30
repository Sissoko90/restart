package com.restart.analytics_service.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Un refus dont le motif a ete REDIGE pour celui qui a fait la demande.
 *
 * <p>{@code GlobalExceptionHandler} rend son motif ; tout autre
 * {@code ResponseStatusException} est traite comme interne et ne rend que le
 * libelle du statut. Le constructeur refuse 401, 403 et 5xx : ce qui passe par
 * ici decrit la DEMANDE (type d'evenement inconnu, champ requis manquant).
 */
public class RefusExplique extends ResponseStatusException {

    public RefusExplique(HttpStatus statut, String motifPourLAppelant) {
        super(verifier(statut), motifPourLAppelant);
    }

    private static HttpStatus verifier(HttpStatus statut) {
        if (statut == HttpStatus.UNAUTHORIZED || statut == HttpStatus.FORBIDDEN
                || statut.is5xxServerError()) {
            throw new IllegalArgumentException(
                    "RefusExplique rend son motif a l'appelant : " + statut
                            + " n'a rien a lui expliquer.");
        }
        return statut;
    }

    /** Le cas courant : la demande est mal formee, et on dit pourquoi. */
    public static RefusExplique demandeInvalide(String motif) {
        return new RefusExplique(HttpStatus.BAD_REQUEST, motif);
    }

    /** La ressource demandee n'existe pas. */
    public static RefusExplique introuvable(String motif) {
        return new RefusExplique(HttpStatus.NOT_FOUND, motif);
    }
}
