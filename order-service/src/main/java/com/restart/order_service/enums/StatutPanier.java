package com.restart.order_service.enums;

/**
 * L'etat d'un panier.
 *
 * <p>{@link #ABANDONNE} existe pour la mesure et non pour le menage : un panier
 * ferme sans commande est le signal le plus direct d'un parcours d'achat qui
 * echoue, et le supprimer effacerait precisement ce qu'on veut compter.
 *
 * <p>{@link #EN_COURS} est un etat TRANSITOIRE, pose le temps d'un passage en
 * caisse : il sort le panier de l'index unique des paniers OUVERT et sert de
 * verrou contre deux validations concurrentes. Un passage reussi le fait passer
 * a {@link #CONVERTI} ; un echec le ramene a {@link #OUVERT} (compensation).
 */
public enum StatutPanier {
    OUVERT,
    EN_COURS,
    CONVERTI,
    ABANDONNE
}
