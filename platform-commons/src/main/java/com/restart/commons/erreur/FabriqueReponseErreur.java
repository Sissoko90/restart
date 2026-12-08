package com.abdatytch.commons.erreur;

import java.util.Map;

/**
 * Monte une {@link ReponseErreur} à partir d'un {@link CodeErreur}.
 *
 * <p>Point unique d'assemblage, partagé par les {@code GlobalExceptionHandler}
 * des services : le statut et le message par défaut viennent du code, le
 * service et le message interpolé sont fournis par l'appelant. Évite que chaque
 * handler recompose l'enveloppe à la main (source des divergences passées).
 */
public final class FabriqueReponseErreur {

    private FabriqueReponseErreur() {
    }

    /** Depuis le code seul : message = libellé par défaut du code. */
    public static ReponseErreur depuis(CodeErreur code, String service) {
        return depuis(code, code.messageParDefaut(), service, null);
    }

    /** Depuis le code + un message déjà interpolé (ex. celui de l'exception). */
    public static ReponseErreur depuis(CodeErreur code, String message, String service) {
        return depuis(code, message, service, null);
    }

    /** Forme complète, avec les erreurs de saisie ({@code details}). */
    public static ReponseErreur depuis(CodeErreur code, String message, String service,
                                       Map<String, String> details) {
        return ReponseErreur.builder()
                .errorCode(code.code())
                .message(message != null ? message : code.messageParDefaut())
                .status(code.statut().value())
                .service(service)
                .details(details)
                .build();
    }

    /** Depuis une {@link ExceptionMetier} : son code + son message déjà interpolé. */
    public static ReponseErreur depuis(ExceptionMetier ex, String service) {
        return depuis(ex.getCodeErreur(), ex.getMessage(), service, null);
    }
}
