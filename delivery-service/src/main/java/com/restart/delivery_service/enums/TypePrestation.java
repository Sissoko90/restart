package com.restart.delivery_service.enums;

/**
 * Qui exécute la livraison.
 *
 * <p>Le MÊME moteur de dispatch sert les deux (contraintes dures puis score
 * pondéré) : la distinction ne change pas la logique d'affectation, seulement le
 * destinataire de la rémunération et la provenance du livreur. L'intégration
 * d'API partenaire (webhooks, suivi externe) est différée en P4.
 */
public enum TypePrestation {

    /** Flotte interne SanKadi : le livreur est un {@code livreur} enregistré. */
    INTERNAL_FLEET,

    /** Prestataire tiers géré : la mission est offerte à un {@code partenaire}. */
    PARTNER_MANAGED
}
