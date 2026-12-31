package com.restart.delivery_service.enums;

/**
 * Le cycle d'une invitation de livreur émise par un partenaire.
 *
 * <p>Le partenaire NE lie pas un compte arbitraire : il invite (par un contact
 * qu'il connaît) et le {@code livreur} n'est créé qu'à l'acceptation, par
 * l'invité lui-même, authentifié — son {@code sub} devient alors le compte
 * rattaché. L'invitation naît {@link #EN_ATTENTE} ; elle devient {@link #ACCEPTEE}
 * à l'usage unique, {@link #REVOQUEE} si le partenaire la retire, ou
 * {@link #EXPIREE} passé son échéance. Seule une invitation {@code EN_ATTENTE} et
 * non échue peut être acceptée (garde dans la requête de réclamation).
 */
public enum StatutInvitation {

    /** Émise, en attente d'acceptation par l'invité. */
    EN_ATTENTE,

    /** Acceptée : un livreur a été créé pour le compte de l'invité (usage unique). */
    ACCEPTEE,

    /** Retirée par le partenaire avant acceptation. */
    REVOQUEE,

    /** Échéance dépassée sans acceptation. */
    EXPIREE
}
