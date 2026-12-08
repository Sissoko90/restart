package com.abdatytch.interface_service.exception;

import com.abdatytch.commons.erreur.CodeErreur;

/**
 * Exception métier de base pour interface-service.
 *
 * <p>Deux modes coexistent le temps de la migration :
 * <ul>
 *   <li><b>catalogue</b> ({@link CodeErreur}) — la forme cible : le statut HTTP
 *       et le code rendu viennent de {@code CodeErreurInterface} ;</li>
 *   <li><b>chaîne legacy</b> — les sites historiques (surface « dev »
 *       utilisateurs/projets) passent encore un code sous forme de chaîne. Le
 *       handler l'émet sous le MÊME champ {@code errorCode} et déduit un statut
 *       de son suffixe, en attendant leur bascule vers le catalogue.</li>
 * </ul>
 * L'ordre « message d'abord » est conservé pour coller aux sites d'appel.
 */
public class BusinessException extends RuntimeException {

    private final transient CodeErreur codeErreur; // peut être null (mode legacy)
    private final String codeLegacy;               // peut être null (mode catalogue)

    // ---- Mode catalogue (forme cible) ----------------------------------------

    public BusinessException(CodeErreur codeErreur) {
        super(codeErreur.messageParDefaut());
        this.codeErreur = codeErreur;
        this.codeLegacy = null;
    }

    public BusinessException(String message, CodeErreur codeErreur) {
        super(message);
        this.codeErreur = codeErreur;
        this.codeLegacy = null;
    }

    public BusinessException(String message, CodeErreur codeErreur, Throwable cause) {
        super(message, cause);
        this.codeErreur = codeErreur;
        this.codeLegacy = null;
    }

    // ---- Mode legacy (chaîne), conservé pour les sites non encore bascules ----

    public BusinessException(String message) {
        super(message);
        this.codeErreur = null;
        this.codeLegacy = "BUSINESS_ERROR";
    }

    public BusinessException(String message, String codeLegacy) {
        super(message);
        this.codeErreur = null;
        this.codeLegacy = codeLegacy;
    }

    public BusinessException(String message, String codeLegacy, Throwable cause) {
        super(message, cause);
        this.codeErreur = null;
        this.codeLegacy = codeLegacy;
    }

    /** Le code du catalogue, ou {@code null} si l'exception est en mode legacy. */
    public CodeErreur getCodeErreur() {
        return codeErreur;
    }

    /** La chaîne de code rendue au client, quel que soit le mode. */
    public String getErrorCode() {
        return codeErreur != null ? codeErreur.code() : codeLegacy;
    }
}
