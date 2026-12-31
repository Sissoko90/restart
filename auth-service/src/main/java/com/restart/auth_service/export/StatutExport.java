package com.restart.auth_service.export;

/**
 * État d'une demande d'export.
 *
 * <p>L'assemblage se fait en arrière-plan : la personne reçoit son identifiant
 * de demande immédiatement, puis interroge l'état jusqu'à ce qu'il passe à
 * {@link #PRET}. {@link #ECHEC} est un état terminal honnête — mieux qu'un
 * {@code EN_COURS} éternel qui laisserait croire à un traitement encore vivant.
 */
public enum StatutExport {
    EN_COURS,
    PRET,
    ECHEC
}
