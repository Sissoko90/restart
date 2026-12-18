package com.restart.commons.politique;

import java.util.Map;

/**
 * Instantané en mémoire de la politique de sécurité publiée
 * ({@code security:politique}, Redis DB0), <b>sans dépendance Redis</b> : c'est
 * un simple porteur de valeurs + parseur. Chaque service lit le hash avec son
 * propre template (en DB0) et pousse la carte ici via {@link #mettreAJour}.
 *
 * <h2>Pourquoi un instantané</h2>
 *
 * Certains paramètres (le débit) sont lus sur le chemin de CHAQUE requête. Un
 * {@code HGET} par requête ajouterait un aller-retour Redis au chemin critique.
 * Le service rafraîchit donc cet instantané périodiquement (hors chemin requête)
 * et les points d'application lisent la copie mémoire, gratuitement. Sur les
 * chemins non chauds (connexion, émission de jeton), le même objet sert à parser
 * après une lecture ponctuelle.
 *
 * <h2>Ne fait jamais échouer l'application</h2>
 *
 * Les accesseurs se replient sur la valeur par défaut de l'appelant (sa
 * configuration locale) quand la clé est absente ou illisible. security-service
 * valide déjà type et bornes à l'écriture ; ce porteur ne les revérifie pas.
 */
public final class SnapshotPolitique {

    private volatile Map<String, String> valeurs = Map.of();

    /**
     * Remplace l'instantané. Une carte nulle ou vide est ignorée : un cache
     * momentanément injoignable ne doit pas vider la politique en mémoire.
     */
    public void mettreAJour(Map<String, String> nouvelles) {
        if (nouvelles != null && !nouvelles.isEmpty()) {
            this.valeurs = nouvelles;
        }
    }

    /** Entier du paramètre, ou {@code defaut} si absent/vide/non numérique. */
    public int entier(String cle, int defaut) {
        String brut = valeurs.get(cle);
        if (brut == null || brut.isBlank()) {
            return defaut;
        }
        try {
            return Integer.parseInt(brut.trim());
        } catch (NumberFormatException e) {
            return defaut;
        }
    }

    /** Booléen du paramètre, ou {@code defaut} si absent/vide. */
    public boolean booleen(String cle, boolean defaut) {
        String brut = valeurs.get(cle);
        if (brut == null || brut.isBlank()) {
            return defaut;
        }
        return Boolean.parseBoolean(brut.trim());
    }
}
