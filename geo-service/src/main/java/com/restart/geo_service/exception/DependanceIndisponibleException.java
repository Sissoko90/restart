package com.restart.geo_service.exception;

/**
 * Dépendance externe injoignable, SIGNAL INTERNE au module.
 *
 * <p>Levée quand le disjoncteur d'un fournisseur (ex. Valhalla) est OUVERT :
 * l'appel n'a pas lieu, on le sait d'avance. Elle n'est pas destinée à franchir
 * la frontière HTTP — l'appelant du port de routage la rattrape et REPLIE sur la
 * ligne droite (haversine). Elle n'est donc jamais rendue au client.
 */
public class DependanceIndisponibleException extends RuntimeException {

    public DependanceIndisponibleException(String dependance) {
        super("Dépendance externe indisponible : " + dependance);
    }
}
