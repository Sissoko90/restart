package com.restart.payment_service.config;

import com.restart.commons.resilience.DisjoncteurSortant;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.payment_service.enums.CodeErreurPaiement;
import com.restart.payment_service.exception.PaiementException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Le disjoncteur des appels sortants de payment-service (vers les fournisseurs
 * de paiement). Le mécanisme vit dans platform-commons ; seul le vocabulaire
 * d'erreurs de CE module lui est injecté — même patron que notification-service
 * et auth-service.
 *
 * <p>Protégé : les appels Orange (token, init, statut). Un REFUS du fournisseur
 * (clé marchande invalide, devise, montant) n'ouvre PAS le disjoncteur — il
 * prouve que le fournisseur a répondu. Seule une indisponibilité (transport,
 * délai, 5xx) compte.
 */
@Configuration
public class DisjoncteurSortantConfig {

    @Bean
    public IDisjoncteurSortant disjoncteurSortant(
            CircuitBreakerRegistry registre,
            @Value("${resilience.sortant.taux-echec-pourcent:50}") float tauxDEchec,
            @Value("${resilience.sortant.fenetre-appels:10}") int fenetre,
            @Value("${resilience.sortant.appels-minimum:5}") int appelsMinimum,
            @Value("${resilience.sortant.attente-ouvert-secondes:30}") long attenteOuvert) {
        return pour(registre, tauxDEchec, fenetre, appelsMinimum, attenteOuvert);
    }

    /**
     * Fabrique publique (et non un simple corps de {@code @Bean}) : un test peut
     * construire le disjoncteur RÉEL de production pour vérifier qu'il s'ouvre
     * vraiment, au lieu d'un faux vert sur une règle que personne n'exécute.
     */
    public static IDisjoncteurSortant pour(CircuitBreakerRegistry registre,
                                           float tauxDEchec,
                                           int fenetre,
                                           int appelsMinimum,
                                           long attenteOuvert) {
        return new DisjoncteurSortant(registre,
                DisjoncteurSortantConfig::estUneIndisponibilite,
                nom -> new PaiementException(CodeErreurPaiement.FOURNISSEUR_INDISPONIBLE,
                        "Fournisseur de paiement momentanément indisponible"),
                tauxDEchec, fenetre, appelsMinimum, attenteOuvert);
    }

    /**
     * Seule une indisponibilité du fournisseur compte comme un échec.
     *
     * <p>Un refus métier (code {@code INITIATION_REFUSEE}, {@code FOURNISSEUR_INACTIF},
     * {@code MONTANT_HORS_BORNES}) prouve que le fournisseur fonctionne : ne pas
     * l'ouvrir. Ce que l'appelant n'a pas traduit (transport, délai) compte, sauf
     * un {@link IllegalArgumentException} (erreur de programmation).
     */
    static boolean estUneIndisponibilite(Throwable erreur) {
        if (erreur instanceof PaiementException paiement) {
            return paiement.getCode().name().contains("INDISPONIBLE");
        }
        return !(erreur instanceof IllegalArgumentException);
    }
}
