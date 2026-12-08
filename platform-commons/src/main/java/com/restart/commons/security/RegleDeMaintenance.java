package com.abdatytch.commons.security;

import java.util.Objects;

/**
 * Une regle de maintenance <b>par chemin</b> : coupe un endpoint precis d'un
 * service, pour une methode HTTP donnee, sans couper le reste du service.
 *
 * <h2>Pourquoi une regle par chemin, et pas seulement par service</h2>
 *
 * {@link CacheDeMaintenance} portait, par service, un seul message et une seule
 * echeance : couper un service, c'etait le couper <b>entier</b>. Or une mise a
 * jour touche souvent une seule surface — la creation d'une commande, le depot
 * d'un media — pendant que le reste du service doit continuer de repondre.
 *
 * <p>Une regle porte donc trois choses de plus qu'un drapeau : la <b>methode</b>
 * (couper les ecritures sans couper les lectures), le <b>motif de chemin</b>
 * (couper {@code /orders} sans couper {@code /products}), et son propre
 * <b>message</b> (« la commande est momentanement indisponible » n'est pas
 * « le catalogue est en maintenance »).
 *
 * <h2>Le motif est le chemin que le SERVICE voit, pas le chemin public</h2>
 *
 * Le motif est exprime dans les coordonnees de la documentation OpenAPI du
 * service — {@code /admin/accounts/{id}/unlock}, et non
 * {@code /api/v1/auth-admin/accounts/{id}/unlock}. C'est volontaire : le
 * gateway connait deja la fonction qui ramene un chemin public sur le chemin
 * interne ({@code CheminCible.pour}), et c'est ce chemin interne que la
 * documentation decrit. Stocker le chemin public obligerait l'interface a
 * recomposer le prefixe de chaque service, donc a tenir une table de
 * correspondance de plus — exactement ce que cette plateforme evite.
 *
 * <p>Le rapprochement motif/chemin (gestion de {@code {id}} et {@code **}) est
 * fait par le gateway, qui dispose de {@code PathPattern} ; ce module ne porte
 * que la donnee, sans dependance web.
 */
public final class RegleDeMaintenance {

    /** Valeur de {@link #methode} signifiant « toutes les methodes ». */
    public static final String TOUTES_METHODES = "*";

    private final String methode;
    private final String motif;
    private final String message;
    private final String echeance;

    /**
     * @param methode  methode HTTP en majuscules ({@code GET}, {@code POST}…),
     *                 ou {@link #TOUTES_METHODES} pour toutes
     * @param motif    motif de chemin, dans les coordonnees du service
     * @param message  ce que lira l'appelant pendant la coupure
     * @param echeance fin annoncee au format ISO-8601, ou chaine vide si la
     *                 coupure n'a pas de terme
     */
    public RegleDeMaintenance(String methode, String motif, String message, String echeance) {
        this.methode = methode;
        this.motif = motif;
        this.message = message;
        this.echeance = echeance == null ? "" : echeance;
    }

    public String methode() {
        return methode;
    }

    public String motif() {
        return motif;
    }

    public String message() {
        return message;
    }

    /** Fin annoncee au format ISO-8601, ou chaine vide si sans terme. */
    public String echeance() {
        return echeance;
    }

    /**
     * La regle s'applique-t-elle a cette methode ?
     *
     * <p>{@link #TOUTES_METHODES} s'applique a tout. La comparaison ignore la
     * casse : la methode d'une requete arrive en majuscules, mais une regle
     * saisie {@code get} ne doit pas rater {@code GET} en silence.
     */
    public boolean couvreLaMethode(String methodeRequete) {
        if (TOUTES_METHODES.equals(methode)) {
            return true;
        }
        return methode != null && methode.equalsIgnoreCase(methodeRequete);
    }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) {
            return true;
        }
        if (!(autre instanceof RegleDeMaintenance regle)) {
            return false;
        }
        return Objects.equals(methode, regle.methode)
                && Objects.equals(motif, regle.motif)
                && Objects.equals(message, regle.message)
                && Objects.equals(echeance, regle.echeance);
    }

    @Override
    public int hashCode() {
        return Objects.hash(methode, motif, message, echeance);
    }

    @Override
    public String toString() {
        return "RegleDeMaintenance[" + methode + " " + motif + "]";
    }
}
