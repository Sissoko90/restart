package com.restart.auth_service.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Statistiques RÉELLES sur les comptes, agrégées depuis la table {@code users}.
 *
 * <h2>Pourquoi ces chiffres vivent ici, et pas ailleurs</h2>
 *
 * La table {@code users} d'auth-service est la source de vérité de l'identité :
 * statut, rôle, vérifications de contact et seconds facteurs y sont. Aucun autre
 * service ne peut les compter. Le tableau de bord d'administration lit donc ces
 * chiffres ici.
 *
 * <h2>Des comptes, jamais des identités</h2>
 *
 * Tout est agrégé — des nombres, des totaux par jour. Aucune donnée personnelle
 * ne sort : la synthèse reste compatible avec l'effacement RGPD, qui vide une
 * ligne sans changer un décompte.
 *
 * <h2>Ce qui est honnête ici</h2>
 *
 * {@code inscriptionsParJour} est une vraie série, calculée par
 * {@code GROUP BY} sur {@code created_at} — pas un historique inventé. La
 * fenêtre est explicite ({@code fenetreJours}) pour qu'on sache sur quoi porte
 * la courbe. {@code nouveaux} et {@code actifsRecents} se lisent sur la même
 * fenêtre.
 *
 * @param total              nombre total de comptes
 * @param actifs             comptes actifs ({@code is_active})
 * @param inactifs           comptes désactivés (bloqués)
 * @param verrouilles        comptes temporairement verrouillés ({@code is_locked})
 * @param emailVerifies      comptes dont l'adresse est vérifiée
 * @param telephoneVerifies  comptes dont le numéro est vérifié
 * @param avec2fa            comptes avec au moins un second facteur (TOTP, SMS ou courriel)
 * @param nouveaux           comptes créés dans la fenêtre
 * @param actifsRecents      comptes connectés dans la fenêtre
 * @param fenetreJours       largeur de la fenêtre, en jours
 * @param parRole            nombre de comptes par rôle
 * @param inscriptionsParJour inscriptions, un point par jour, sur la fenêtre
 */
public record StatistiquesUtilisateurs(
        long total,
        long actifs,
        long inactifs,
        long verrouilles,
        long emailVerifies,
        long telephoneVerifies,
        long avec2fa,
        long nouveaux,
        long actifsRecents,
        int fenetreJours,
        Map<String, Long> parRole,
        List<PointParJour> inscriptionsParJour) {

    /** Un point de la courbe d'inscriptions : un jour, un nombre. */
    public record PointParJour(LocalDate jour, long nombre) {
    }
}
