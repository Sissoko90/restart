package com.restart.payment_service.service;

import com.restart.payment_service.enums.CodeFournisseur;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sait si les SECRETS d'un fournisseur sont présents en environnement.
 *
 * <p>Les secrets ne vivent qu'en variables d'environnement (injectées par
 * config-repo via {@code ${...}}), JAMAIS en base ni exposés. Ce composant ne
 * lit que leur PRÉSENCE — il ne renvoie jamais leur valeur. Un fournisseur ne
 * peut être activé que si {@link #estConfigure(CodeFournisseur)} est vrai.
 */
@Component
public class ConfigurationSecretsFournisseurs {

    @Value("${payment.orange.basic-auth:}")
    private String orangeBasicAuth;

    @Value("${payment.orange.merchant-key:}")
    private String orangeMerchantKey;

    @Value("${payment.moov.api-key:}")
    private String moovApiKey;

    @Value("${payment.stripe.secret-key:}")
    private String stripeSecretKey;

    /** Les secrets requis par ce fournisseur sont-ils tous renseignés ? */
    public boolean estConfigure(CodeFournisseur code) {
        return switch (code) {
            case ORANGE_MONEY -> present(orangeBasicAuth) && present(orangeMerchantKey);
            case MOOV -> present(moovApiKey);
            case STRIPE -> present(stripeSecretKey);
        };
    }

    private boolean present(String valeur) {
        return valeur != null && !valeur.isBlank();
    }
}
