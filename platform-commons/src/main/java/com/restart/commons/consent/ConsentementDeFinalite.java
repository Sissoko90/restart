package com.restart.commons.consent;

import java.util.Locale;
import java.util.Map;

/**
 * Le consentement d'une personne, FINALITÉ par finalité.
 *
 * <h2>Pourquoi cette classe vit dans platform-commons</h2>
 *
 * Même raison que {@link com.restart.commons.notification.ConsentementDeNotification} :
 * trois endroits doivent s'accorder sur le NOM des clés —
 * <ul>
 *   <li>le futur service d'analytics / recommandation, qui les LIT pour décider
 *       s'il a le droit de collecter ou de personnaliser ;</li>
 *   <li>setting-service, qui les STOCKE dans son magasin par utilisateur
 *       ({@code user_setting}) — magasin à clés libres, donc rien ne l'empêche
 *       d'en inventer une voisine ;</li>
 *   <li>l'interface, qui les ÉCRIT quand la personne règle sa vie privée.</li>
 * </ul>
 *
 * <p>Une convention qui vit à trois endroits finit par diverger ; le symptôme
 * serait le pire : la personne refuse le suivi, l'interface écrit
 * {@code consentement.tracking}, le collecteur lit
 * {@code consentement.finalite.tracking}, ne trouve rien, applique son défaut —
 * et le suivi continue.
 *
 * <h2>Pourquoi le magasin de setting-service et NON une table dédiée</h2>
 *
 * Décisif pour le RGPD : en vivant dans {@code user_setting}, ces clés sont
 * <b>effacées automatiquement</b> par {@code SettingErasureService} lors d'une
 * demande d'effacement, et <b>incluses dans l'export</b> via la source
 * setting-service. Une table de consentement séparée serait une seconde liste
 * à effacer et à exporter à part — et un consentement oublié par un effacement
 * est un problème réglementaire, pas un détail.
 *
 * <h2>Ce que cette classe ne décide PAS</h2>
 *
 * Les valeurs par défaut. Elles appartiennent au service qui lit (politique
 * d'exploitation). Par prudence RGPD, l'absence doit valoir REFUS côté lecteur
 * tant que la personne ne s'est pas prononcée — mais c'est le lecteur qui
 * tranche, pas ce contrat.
 */
public final class ConsentementDeFinalite {

    /**
     * Préfixe des clés de consentement par finalité.
     *
     * <p>Distinct de {@code notifications.canal.*} (consentement de REMISE d'un
     * message) : ici il s'agit du droit de TRAITER les données à une fin
     * donnée. Les confondre mélangerait « ne m'envoie pas de SMS » et « ne
     * m'analyse pas ».
     */
    public static final String PREFIXE = "consentement.finalite.";

    /**
     * Les finalités de traitement pour lesquelles un consentement est recueilli.
     *
     * <ul>
     *   <li>{@link #ANALYTICS} : mesure d'audience / produit sur des données
     *       rattachables à la personne (au-delà des agrégats anonymes).</li>
     *   <li>{@link #MARKETING} : ciblage et campagnes.</li>
     *   <li>{@link #TRACKING} : suivi comportemental fin (parcours, événements
     *       d'interaction attribués à la personne).</li>
     *   <li>{@link #PERSONNALISATION} : recommandations personnalisées fondées
     *       sur l'historique autorisé.</li>
     * </ul>
     */
    public enum Finalite {
        ANALYTICS,
        MARKETING,
        TRACKING,
        PERSONNALISATION
    }

    private ConsentementDeFinalite() {
    }

    /**
     * La clé de préférence d'une finalité, en minuscules (le magasin compare les
     * clés littéralement : {@code ...TRACKING} ≠ {@code ...tracking}).
     *
     * @return par exemple {@code consentement.finalite.tracking}
     */
    public static String cle(Finalite finalite) {
        return PREFIXE + finalite.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Lit un consentement de finalité dans les préférences d'une personne.
     *
     * <p>Trois réponses, et la troisième compte : {@code true} accordé,
     * {@code false} refusé, {@code null} <b>absent</b> (la personne ne s'est pas
     * prononcée — cas de la quasi-totalité des comptes). Toute valeur autre que
     * « true » vaut REFUS (une valeur abîmée ne doit pas rouvrir un traitement
     * que la personne pensait avoir refusé) ; seul l'ABSENT reste {@code null},
     * laissant le lecteur appliquer sa politique (par défaut : refus avant
     * expression).
     *
     * @param preferences les préférences de la personne, clé vers valeur
     * @param finalite    la finalité concernée
     * @return {@code null} si la personne n'a rien exprimé pour cette finalité
     */
    public static Boolean lire(Map<String, String> preferences, Finalite finalite) {
        if (preferences == null) {
            return null;
        }
        String valeur = preferences.get(cle(finalite));
        if (valeur == null || valeur.isBlank()) {
            return null;
        }
        return "true".equalsIgnoreCase(valeur.strip());
    }
}
