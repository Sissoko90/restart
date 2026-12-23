package com.restart.delivery_service.enums;

/**
 * L'état d'une ligne du grand-livre de règlement.
 *
 * <h2>Le grand-livre est IMMUABLE</h2>
 *
 * Une ligne posée ne change pas : une correction se fait par une ligne de
 * compensation, jamais par réécriture — c'est ce qui empêche un même montant
 * d'être réglé deux fois. {@link #REGLE} et {@link #ANNULE} ne modifient donc
 * pas le montant, seulement l'état de cette ligne.
 *
 * <p>Le versement réel (vers payment-service) est DIFFÉRÉ : aucun rail de
 * décaissement fournisseur n'existe aujourd'hui. Les lignes restent donc
 * {@link #A_REGLER} dans cette tranche ; {@link #REGLE} est prévu pour quand le
 * décaissement existera.
 */
public enum StatutReglement {

    /** Montant net arrêté, en attente de versement. */
    A_REGLER,

    /** Versement effectué (différé : nécessite le rail de décaissement). */
    REGLE,

    /** Ligne neutralisée par compensation (le montant reste tracé). */
    ANNULE
}
