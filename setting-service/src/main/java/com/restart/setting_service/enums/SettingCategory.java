package com.restart.setting_service.enums;

/**
 * Regroupement fonctionnel d'un paramètre système.
 *
 * <p>Correspond au bloc {@code settings.system} de
 * {@code config-repo/dev/setting-service-dev.yml}. Il n'en reste qu'un : les
 * deux autres categories sont parties vers les services qui APPLIQUENT leurs
 * reglages — voir les deux notes en fin de fichier.
 */
public enum SettingCategory {

    /** Comportement général de la plateforme (maintenance, inscriptions...). */
    SYSTEM,

    /**
     * Disponibilité des canaux de notification, décidée par l'administration.
     *
     * <h2>Pourquoi cette catégorie est REVENUE</h2>
     *
     * Elle avait été retirée (V3) pour une seule raison : ses clés étaient
     * modifiables mais <b>lues par personne</b>. Un administrateur qui coupait
     * les SMS ne changeait rien — ils continuaient de partir.
     *
     * <p>Elle revient parce que ce défaut est corrigé : notification-service lit
     * désormais ces clés (via {@code /internal/settings/system}) et les APPLIQUE
     * sur le chemin d'envoi — un canal désactivé ici n'est plus proposé à la
     * personne ni essayé à l'envoi. L'interrupteur a enfin un effet, donc il a
     * sa place dans l'administration.
     *
     * <p>Distincte du consentement PAR PERSONNE (clés {@code notifications.canal.<canal>}
     * du magasin par utilisateur) : « la plateforme autorise ce canal » et « moi
     * j'accepte ce canal » sont deux questions, et la première prime — un canal
     * coupé par l'administration ne part pour personne, quel qu'ait été son choix.
     */
    NOTIFICATIONS;

    // SECURITY a été RETIRÉE : la politique de sécurité est portée par
    // security-service, typée, bornée et publiée dans Redis. La garder ici
    // aurait laissé deux magasins pour une même décision — le défaut qui a fait
    // qu'un verrouillage administrateur ne verrouillait personne dans ce dépôt.
    //
    // La valeur n'est pas conservée en obsolète : une catégorie sans aucune clé
    // laisserait croire qu'il existe des paramètres de sécurité ici, et une
    // interface les afficherait comme une section vide.

}
