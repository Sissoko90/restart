package com.restart.payment_service.service.fournisseur;

import com.restart.payment_service.enums.CodeErreurPaiement;
import com.restart.payment_service.enums.CodeFournisseur;
import com.restart.payment_service.exception.PaiementException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Trouve l'implémentation d'un fournisseur par son {@link CodeFournisseur}.
 *
 * <p>Toutes les implémentations de {@link IFournisseurDePaiement} sont injectées
 * et indexées par leur code. Ajouter Moov ou Stripe = ajouter un bean, rien à
 * changer ici. Un fournisseur demandé sans implémentation (ex. activé en base
 * mais pas encore codé) est un {@link CodeErreurPaiement#FOURNISSEUR_INACTIF}.
 */
@Component
public class SelecteurDeFournisseur {

    private final Map<CodeFournisseur, IFournisseurDePaiement> parCode;

    public SelecteurDeFournisseur(List<IFournisseurDePaiement> fournisseurs) {
        this.parCode = fournisseurs.stream()
                .collect(Collectors.toMap(IFournisseurDePaiement::code, Function.identity()));
    }

    public IFournisseurDePaiement pour(CodeFournisseur code) {
        IFournisseurDePaiement f = parCode.get(code);
        if (f == null) {
            throw new PaiementException(CodeErreurPaiement.FOURNISSEUR_INACTIF,
                    "Aucune implémentation pour le fournisseur " + code);
        }
        return f;
    }

    public boolean estImplemente(CodeFournisseur code) {
        return parCode.containsKey(code);
    }
}
