package com.restart.payment_service.exception;

/**
 * Le fournisseur a refusé l'{@code order_id} car déjà vu (Orange, erreur 1204 :
 * « Order Already exists »). Signal interne : le service régénère une
 * {@code referenceUnique} et réessaie UNE fois. Ne remonte pas au client.
 */
public class ReferenceUniqueDejaVueException extends RuntimeException {

    public ReferenceUniqueDejaVueException(String message) {
        super(message);
    }
}
