package com.restart.payment_service.exception;

import com.restart.payment_service.enums.CodeErreurPaiement;
import lombok.Getter;

/**
 * Erreur métier du paiement, portant un {@link CodeErreurPaiement}.
 *
 * <p>Le code est obligatoire (posé par l'unique constructeur) : le disjoncteur
 * et le {@code GlobalExceptionHandler} s'appuient dessus sans garde sur null.
 */
@Getter
public class PaiementException extends RuntimeException {

    private final CodeErreurPaiement code;

    public PaiementException(CodeErreurPaiement code, String message) {
        super(message);
        this.code = code;
    }
}
