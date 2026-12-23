package com.restart.notification_service.service;

import java.util.Map;

/**
 * Le lien de navigation d'une notification : ou mene un clic.
 *
 * <h2>Pourquoi cote serveur</h2>
 *
 * Calcule ICI, a partir du MODELE de la notification (et, au besoin, de ses
 * variables), pour qu'il n'y ait qu'UNE source de la correspondance
 * notification -> ecran. Le frontend web et un futur client mobile naviguent
 * alors vers le meme {@code lien} sans reimplementer la regle, qui divergerait.
 *
 * <p>Rend {@code null} quand aucune destination n'a de sens : le client affiche
 * alors une notification NON cliquable, ce qui vaut mieux qu'un lien mort.
 *
 * <h2>Les chemins</h2>
 *
 * Ce sont les chemins du registre frontend ({@code src/app/paths.ts}), en
 * relatif : le client fait {@code navigate(lien)}. Un renommage de route cote
 * frontend doit se refleter ici — c'est le cout assume d'un lien calcule au
 * serveur, en echange d'une regle unique.
 *
 * <p>Aucune donnee personnelle ne sort par ce canal : seule une route, qui
 * pointe une ressource dont le destinataire est deja proprietaire.
 */
public final class CalculateurDeLien {

    private static final String COMPTE = "/compte";
    private static final String COMPTE_SECURITE = "/compte/securite";
    private static final String COMPTE_MA_BOUTIQUE = "/compte/ma-boutique";
    private static final String VENDEUR = "/vendeur";
    private static final String ADMINISTRATION = "/administration";
    private static final String SUIVI = "/suivi";

    private CalculateurDeLien() {
    }

    /**
     * @param modele    le nom du gabarit (ex. {@code securite.nouvelle-connexion})
     * @param variables les variables rendues, pour un futur lien profond
     *                  (ex. vers un produit precis) ; non utilisees aujourd'hui.
     * @return le chemin frontend vers lequel mene la notification, ou
     *         {@code null} si aucune destination dediee n'existe.
     */
    public static String lienPour(String modele, Map<String, String> variables) {
        if (modele == null || modele.isBlank()) {
            return null;
        }
        // Securite du compte : connexions, appareils, mot de passe, contacts.
        if (modele.startsWith("securite.")) {
            return COMPTE_SECURITE;
        }
        // Decision sur la BOUTIQUE : le suivi du dossier, DANS « Mon SanKadi ».
        // C'est le hub accessible meme non approuve (l'espace vendeur, lui, est
        // reserve a une boutique approuvee) : on y lit le motif et on complete.
        // Decision OU approbation d'une boutique (deux gabarits : avec/sans motif).
        if (modele.startsWith("market.boutique")) {
            return COMPTE_MA_BOUTIQUE;
        }
        // Decision OU validation d'une PIECE du dossier (media) : meme suivi que la
        // boutique. Le deposant y voit le motif d'un refus et redepose la piece —
        // sans passer par le parcours de creation d'une boutique deja ouverte.
        if (modele.startsWith("media.document")) {
            return COMPTE_MA_BOUTIQUE;
        }
        // Autres decisions de moderation (produit) : l'espace vendeur, ou le
        // destinataire gere ses articles — il y a forcement une boutique approuvee.
        if (modele.startsWith("market.")) {
            return VENDEUR;
        }
        // Quotas et alertes d'exploitation : destines a l'administration.
        if (modele.startsWith("quota.") || modele.startsWith("exploitation.")) {
            return ADMINISTRATION;
        }
        // Jalons de livraison : vers l'ecran de suivi de LA commande. Le suivi
        // est indexe par commande (route frontend /suivi/:orderId), aussi un clic
        // n'a de destination precise que si la variable commandeId accompagne la
        // notification ; sans elle, le suivi general reste une destination utile.
        if (modele.startsWith("livraison.")) {
            String commandeId = variables == null ? null : variables.get("commandeId");
            return commandeId == null || commandeId.isBlank() ? SUIVI : SUIVI + "/" + commandeId;
        }
        return switch (modele) {
            case "compte.bienvenue" -> COMPTE;
            case "compte.definir-mot-de-passe" -> COMPTE_SECURITE;
            // projet.* et inconnus : pas d'ecran dedie cote boutique -> non cliquable.
            default -> null;
        };
    }
}
