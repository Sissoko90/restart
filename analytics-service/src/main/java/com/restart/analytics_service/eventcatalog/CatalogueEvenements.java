package com.restart.analytics_service.eventcatalog;

import com.restart.analytics_service.dto.request.EvenementRequest;
import com.restart.analytics_service.exception.RefusExplique;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Valide un evenement entrant contre le catalogue ferme.
 *
 * <p>Un type inconnu, ou un champ requis absent, est un refus 400 avec motif
 * (via {@link RefusExplique}) : le client doit corriger sa requete. La validation
 * est PUREMENT en memoire (pas d'I/O), donc sans danger sur le chemin requete.
 */
@Component
public class CatalogueEvenements {

    /**
     * Resout et valide le type. Leve {@link RefusExplique} (400) si le type est
     * inconnu ou si un champ requis manque.
     *
     * @return le type reconnu
     */
    public TypeEvenement valider(EvenementRequest requete) {
        TypeEvenement type = TypeEvenement.parLibelle(requete.type())
                .orElseThrow(() -> RefusExplique.demandeInvalide(
                        "Type d'evenement inconnu : " + requete.type()));

        if (type.produitRequis() && requete.produitId() == null) {
            throw RefusExplique.demandeInvalide(
                    "Le champ produitId est requis pour " + type.libelle());
        }

        Map<String, Object> payload = requete.payload();
        for (String cle : type.clesPayloadRequises()) {
            Object valeur = payload == null ? null : payload.get(cle);
            if (valeur == null || (valeur instanceof String s && s.isBlank())) {
                throw RefusExplique.demandeInvalide(
                        "Le champ payload." + cle + " est requis pour " + type.libelle());
            }
        }
        return type;
    }
}
