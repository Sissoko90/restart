package com.restart.analytics_service.exception;

/**
 * Dependance externe injoignable, SIGNAL INTERNE au module.
 *
 * <p>Levee quand le disjoncteur d'une dependance (setting, market, sources de
 * stats) est OUVERT. Elle n'est pas destinee a franchir la frontiere HTTP :
 * l'appelant la rattrape et REPLIE (fail-closed pour le consentement, populaire
 * global pour la reco, section nulle pour la synthese admin).
 */
public class DependanceIndisponibleException extends RuntimeException {

    public DependanceIndisponibleException(String dependance) {
        super("Dependance externe indisponible : " + dependance);
    }
}
