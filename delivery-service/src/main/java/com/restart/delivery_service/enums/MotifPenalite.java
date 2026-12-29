package com.restart.delivery_service.enums;

/**
 * Le motif d'une pénalité infligée à un partenaire : la condition de service
 * imposée par SanKadi qui n'a pas été respectée.
 *
 * <p>Liste FIGÉE (et non texte libre) : une pénalité doit toujours se rattacher à
 * une règle connue, affichable au partenaire et agrégeable. Un cas non prévu passe
 * par {@link #AUTRE}, précisé dans la note. Les libellés lisibles sont portés par
 * le frontend (i18n), pas ici : l'enum n'est que le code stable.
 */
public enum MotifPenalite {

    /** Livraison hors du délai annoncé. */
    RETARD_LIVRAISON,

    /** Colis perdu (jamais remis). */
    COLIS_PERDU,

    /** Colis remis endommagé. */
    COLIS_ENDOMMAGE,

    /** Mission acceptée puis refusée / abandonnée. */
    REFUS_MISSION,

    /** Indisponibilité contraire aux engagements. */
    INDISPONIBILITE,

    /** Livraison hors de la zone de couverture déclarée. */
    HORS_ZONE,

    /** Autre manquement, précisé dans la note. */
    AUTRE
}
