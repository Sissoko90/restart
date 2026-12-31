package com.restart.market_service.enums;

/**
 * La cause d'une variation de stock, telle que l'historique la retient.
 *
 * <p>Chaque ligne de {@code mouvement_stock} en porte une. Elle dit POURQUOI le
 * stock a bouge, pas seulement de combien : une sortie pour une reservation ne
 * se lit pas comme une correction d'inventaire, et l'onglet Stocks du vendeur
 * s'appuie sur cette distinction.
 */
public enum TypeMouvementStock {

    /** Sortie : stock retire par une commande (order-service, chemin interne). */
    RESERVATION,

    /** Entree : stock rendu (commande impayee annulee, ou retour recu). */
    RESTITUTION,

    /** Le vendeur fixe lui-meme une nouvelle valeur de stock (inventaire). */
    AJUSTEMENT,

    /** Entree de reapprovisionnement declaree par le vendeur. */
    REAPPRO,

    /** Correction administrative. */
    CORRECTION
}
