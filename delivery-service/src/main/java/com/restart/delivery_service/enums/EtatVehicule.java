package com.restart.delivery_service.enums;

/**
 * L'état d'exploitation d'un véhicule de la flotte.
 *
 * <p>Distinct de {@code actif} (le booléen qui garde le dispatch) : {@code etat}
 * dit POURQUOI un véhicule est, ou non, dispatchable. {@link #ACTIF} va de pair
 * avec {@code actif = TRUE} ; {@link #INACTIF} (retiré par l'admin) et
 * {@link #PANNE} (immobilisé) vont tous deux avec {@code actif = FALSE} et
 * sortent donc le véhicule du dispatch de la même façon — on les sépare pour
 * l'exploitation, pas pour la candidature. Réparer un véhicule en panne = le
 * réactiver.
 */
public enum EtatVehicule {

    /** En service : candidat au dispatch (si {@code actif = TRUE}). */
    ACTIF,

    /** Retiré de la flotte par l'administration (désactivé). Hors dispatch. */
    INACTIF,

    /** Immobilisé pour panne. Hors dispatch jusqu'à réparation (réactivation). */
    PANNE
}
