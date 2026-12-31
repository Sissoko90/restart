package com.restart.payment_service.constant;

/**
 * Chemins exposés par payment-service (préfixe public /api/v1 ajouté par la
 * passerelle). Déclarés une fois : la passerelle les nomme de son côté
 * (CheminCible), ce service de l'autre, et un test de cohérence veille.
 */
public final class PaymentConstants {

    private PaymentConstants() {
    }

    /** Administration des fournisseurs (rôle ADMIN). */
    public static final String ADMIN_BASE_PATH = "/admin/payments";

    /** Surface utilisateur (fournisseurs actifs, initiation en V2). */
    public static final String PUBLIC_BASE_PATH = "/payments";
}
