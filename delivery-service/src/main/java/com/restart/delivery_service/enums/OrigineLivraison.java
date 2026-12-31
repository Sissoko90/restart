package com.restart.delivery_service.enums;

/**
 * D'où vient la mission.
 *
 * <p>Seule {@link #MARKETPLACE} existe aujourd'hui (une commande payée produit
 * une livraison). Les autres origines — livraison à la demande, interentreprises
 * — sont anticipées pour que le modèle ne confonde pas « commande » et
 * « livraison » : une livraison n'est pas toujours adossée à une commande.
 */
public enum OrigineLivraison {

    /** Adossée à une commande de la marketplace (commande → livraison). */
    MARKETPLACE,

    /** Course à la demande, sans commande (futur). */
    A_LA_DEMANDE,

    /** Flux interentreprises (futur). */
    INTERENTREPRISES
}
