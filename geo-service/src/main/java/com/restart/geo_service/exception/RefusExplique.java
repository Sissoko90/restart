package com.restart.geo_service.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Un refus dont le motif a été RÉDIGÉ pour celui qui a fait la demande.
 *
 * <h2>Pourquoi un TYPE et non un {@code ResponseStatusException} nu</h2>
 *
 * {@code GlobalExceptionHandler} ne peut pas deviner si un motif a été écrit
 * pour l'appelant ou recopié d'une cause interne — Spring lui-même en pose dans
 * ses propres refus. Le type tranche : ce qui passe par {@code RefusExplique}
 * rend son motif ; tout autre {@code ResponseStatusException} est traité comme
 * interne et ne rend que le libellé du statut.
 *
 * <h2>Le constructeur REFUSE 401, 403 et 5xx</h2>
 *
 * Les causes d'un refus d'authentification ne doivent pas être distinguables, et
 * un 5xx porte une cause interne par définition. Ce qui passe par ici décrit la
 * DEMANDE : un pays inconnu, un niveau obligatoire manquant, une géométrie
 * illisible, une ressource absente.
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
}
