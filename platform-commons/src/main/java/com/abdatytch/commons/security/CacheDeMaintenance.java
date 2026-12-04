package com.abdatytch.commons.security;

import java.util.ArrayList;
import java.util.List;

/**
 * Le format de la valeur stockee dans le hachage {@code security:maintenance},
 * ecrit par security-service et lu par le gateway sur le chemin de CHAQUE
 * requete.
 *
 * <h2>Pourquoi une seule classe pour les deux cotes</h2>
 *
 * Le producteur (security-service, a la publication) et le consommateur (le
 * gateway, a chaque requete) doivent s'accorder au caractere pres : un
 * separateur deplace, et le gateway rend un message tronque avec une echeance
 * absurde pendant une coupure — ce qu'un client lit comme une panne. Deux
 * encodages en miroir, chacun dans son module, finiraient par diverger. Le
 * format vit donc ici, une fois.
 *
 * <h2>Deux formes, distinguees par le PREMIER caractere</h2>
 *
 * <ul>
 *   <li><b>Service entier</b> (ou toute la plateforme) : {@code message|echeance},
 *       format plat historique, deux champs. C'est la forme la plus frequente et
 *       la moins chere a lire.</li>
 *   <li><b>Regles par chemin</b> : un marqueur de controle en tete, puis une
 *       regle par ligne, chaque regle etant {@code methode|motif|message|echeance}.</li>
 * </ul>
 *
 * <p>Le marqueur est un caractere de controle ({@code U+0001}) : un message de
 * maintenance est refuse a la saisie s'il contient un caractere de controle ou
 * le separateur {@code |} (voir la validation de {@code OuvertureDeMaintenanceRequest}).
 * Une valeur « service entier » ne peut donc jamais commencer par ce marqueur,
 * et la distinction est sans ambiguite — sans lire une seconde cle Redis, ce qui
 * garde le cout a l'identique du cas actuel sur le chemin chaud.
 *
 * <h2>Pourquoi pas du JSON</h2>
 *
 * Le gateway lit cette valeur a chaque requete vers un service en maintenance.
 * Un format plat se lit sans desserialiseur ; les champs ne contiennent jamais
 * leurs separateurs, garantis par la validation a l'ecriture. Le meme choix que
 * le {@code message|echeance} d'origine, etendu.
 */
public final class CacheDeMaintenance {

    /** Separateur de champs. Interdit dans un message de maintenance. */
    public static final char SEPARATEUR_CHAMP = '|';

    /** Separateur de regles. Un saut de ligne, interdit dans un message. */
    public static final char SEPARATEUR_REGLE = '\n';

    /**
     * Marqueur de tete d'une valeur « regles par chemin ».
     *
     * <p>{@code U+0001} : interdit dans un message, donc jamais present en tete
     * d'une valeur « service entier ».
     */
    public static final char MARQUEUR_REGLES = '\u0001';

    private CacheDeMaintenance() {
    }

    /**
     * Encode une coupure de service entier (ou de plateforme).
     *
     * @param message  message, deja valide comme exempt de separateur
     * @param echeance fin ISO-8601, ou {@code null}/vide si sans terme
     */
    public static String encoderService(String message, String echeance) {
        return message + SEPARATEUR_CHAMP + (echeance == null ? "" : echeance);
    }

    /** Encode une liste de regles par chemin pour un meme service. */
    public static String encoderRegles(List<RegleDeMaintenance> regles) {
        StringBuilder sortie = new StringBuilder();
        sortie.append(MARQUEUR_REGLES);
        boolean premiere = true;
        for (RegleDeMaintenance regle : regles) {
            if (!premiere) {
                sortie.append(SEPARATEUR_REGLE);
            }
            premiere = false;
            sortie.append(regle.methode()).append(SEPARATEUR_CHAMP)
                    .append(regle.motif()).append(SEPARATEUR_CHAMP)
                    .append(regle.message()).append(SEPARATEUR_CHAMP)
                    .append(regle.echeance());
        }
        return sortie.toString();
    }

    /**
     * La valeur porte-t-elle des regles par chemin ? (Sinon, c'est une coupure
     * de service entier.)
     */
    public static boolean estRegles(String valeur) {
        return valeur != null && !valeur.isEmpty() && valeur.charAt(0) == MARQUEUR_REGLES;
    }

    /**
     * Decode une valeur « service entier » en {@code [message, echeance]}.
     *
     * <p>Decoupe au PREMIER {@code |} : le message n'en contient jamais (garanti
     * a l'ecriture), donc tout ce qui suit est l'echeance, vide comprise.
     */
    public static String[] decoderService(String valeur) {
        int separateur = valeur.indexOf(SEPARATEUR_CHAMP);
        if (separateur < 0) {
            // Pas de separateur : coupure sans echeance, tout est message.
            return new String[]{valeur, ""};
        }
        return new String[]{
                valeur.substring(0, separateur),
                valeur.substring(separateur + 1)
        };
    }

    /**
     * Decode une valeur « regles par chemin ».
     *
     * <p>Une regle mal formee (moins de quatre champs) est ignoree plutot que
     * de faire echouer toute la lecture : une seule regle corrompue ne doit pas
     * rendre tout un service injoignable ni, a l'inverse, tout ouvrir.
     */
    public static List<RegleDeMaintenance> decoderRegles(String valeur) {
        List<RegleDeMaintenance> regles = new ArrayList<>();
        if (!estRegles(valeur)) {
            return regles;
        }
        String corps = valeur.substring(1);
        for (String ligne : corps.split(String.valueOf(SEPARATEUR_REGLE), -1)) {
            if (ligne.isEmpty()) {
                continue;
            }
            // Limite -1 : conserve une echeance vide en dernier champ.
            String[] champs = ligne.split("\\" + SEPARATEUR_CHAMP, -1);
            if (champs.length < 4) {
                continue;
            }
            regles.add(new RegleDeMaintenance(champs[0], champs[1], champs[2], champs[3]));
        }
        return regles;
    }
}
