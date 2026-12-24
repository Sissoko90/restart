package com.restart.delivery_service.service;

import java.time.Year;
import java.util.UUID;

/**
 * Génère une référence lisible et unique de mission : {@code LIV-AAAA-XXXXXXXX}.
 *
 * <p>Le suffixe vient d'un UUID aléatoire (8 hexa) : lisible pour l'exploitation,
 * assez large pour ne pas entrer en collision, et sans compteur partagé (qui
 * serait un point de contention et un secret sur le volume). La colonne porte une
 * contrainte UNIQUE : une collision improbable échouerait franchement plutôt que
 * de passer inaperçue.
 */
public final class ReferenceLivraison {

    private ReferenceLivraison() {
    }

    public static String nouvelle() {
        String suffixe = UUID.randomUUID().toString().replace("-", "")
                .substring(0, 8).toUpperCase();
        return "LIV-" + Year.now().getValue() + "-" + suffixe;
    }
}
