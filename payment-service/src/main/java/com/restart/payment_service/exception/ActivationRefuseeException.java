package com.restart.payment_service.exception;

/**
 * Levée quand on tente d'activer un fournisseur dont les secrets ne sont PAS
 * configurés (clés absentes de l'environnement). On ne peut pas « activer » un
 * moyen de paiement sans ses identifiants.
 */
public class ActivationRefuseeException extends RuntimeException {
    public ActivationRefuseeException(String code) {
        super("Fournisseur " + code + " non configuré : ses secrets sont absents "
                + "de l'environnement. Renseignez-les avant de l'activer.");
    }
}
