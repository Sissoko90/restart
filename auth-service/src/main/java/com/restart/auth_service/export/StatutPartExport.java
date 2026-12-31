package com.restart.auth_service.export;

/**
 * État de la collecte auprès d'un service, au registre de preuve.
 *
 * <p>{@link #VIDE} est une réponse <b>valide</b> et non une anomalie : un
 * service peut n'avoir jamais détenu de donnée sur cette personne. Le distinguer
 * d'{@link #ECHEC} importe : le premier atteste qu'il n'y avait rien, le second
 * qu'on n'a pas pu savoir.
 */
public enum StatutPartExport {
    OK,
    VIDE,
    ECHEC
}
