package com.restart.payment_service.exception;

/** Levée quand un code de fournisseur ne correspond à aucune ligne. */
public class FournisseurIntrouvableException extends RuntimeException {
    public FournisseurIntrouvableException(String code) {
        super("Fournisseur de paiement inconnu : " + code);
    }
}
