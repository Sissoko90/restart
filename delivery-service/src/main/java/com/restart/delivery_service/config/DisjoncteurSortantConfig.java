package com.restart.delivery_service.config;

import com.restart.commons.resilience.DisjoncteurSortant;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.delivery_service.exception.DeliveryException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Le disjoncteur des appels sortants de delivery-service (geo, market,
 * notification). Le mécanisme vit dans platform-commons ; le bean est déclaré ici
 * car ce module ne scanne pas le commun.
 *
 * <p>Posé EXPLICITEMENT au point d'appel (voir {@link IDisjoncteurSortant}) : les
 * annotations {@code @CircuitBreaker} de ce dépôt sont inertes. Une instance par
 * dépendance, jamais partagée.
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
        return new DisjoncteurSortant(registre,
                DisjoncteurSortantConfig::estUneIndisponibilite,
                DeliveryException::dependanceIndisponible,
                tauxDEchec, fenetre, appelsMinimum, attenteOuvert);
    }

    /**
     * Ce que le disjoncteur compte comme panne.
     *
     * <p>Un 4xx de la dépendance dit que NOTRE requête était mauvaise : elle a
     * répondu, elle est saine — ne pas l'ouvrir sur une suite de requêtes
     * invalides. On ne compte que les 5xx et les échecs de transport.
     * {@code IllegalArgumentException} est un défaut d'usage local, pas une panne.
     */
    static boolean estUneIndisponibilite(Throwable erreur) {
        if (erreur instanceof WebClientResponseException http) {
            return http.getStatusCode().is5xxServerError();
        }
        return !(erreur instanceof IllegalArgumentException);
    }
}
