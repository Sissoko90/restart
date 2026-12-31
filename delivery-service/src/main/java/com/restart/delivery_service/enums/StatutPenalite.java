package com.restart.delivery_service.enums;

/**
 * L'état d'une pénalité.
 *
 * <p>Une pénalité {@link #EMISE} est due : elle s'impute sur le net à régler du
 * partenaire (déduction agrégée, sans réécrire les lignes de règlement immuables).
 * {@link #ANNULEE} la neutralise (émise par erreur) — elle cesse alors de compter.
 * On ne « règle » pas une pénalité : elle diminue ce que SanKadi doit, elle n'est
 * pas versée.
 */
public enum StatutPenalite {

    /** Pénalité active : elle s'impute sur le net à régler. */
    EMISE,

    /** Pénalité annulée (émise par erreur) : ne compte plus. */
    ANNULEE
}
