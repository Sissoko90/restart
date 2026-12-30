package com.restart.analytics_service.config;

import com.restart.analytics_service.exception.DependanceIndisponibleException;
import com.restart.commons.resilience.DisjoncteurSortant;
import com.restart.commons.resilience.IDisjoncteurSortant;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Le disjoncteur des appels sortants d'analytics-service (setting-service pour le
 * consentement, market-service pour la revalidation de disponibilite, et les
 * sources de stats federees). Le mecanisme vit dans platform-commons ; le bean
 * est declare ici car ce module ne scanne pas le commun.
 *
 * <p>Le disjoncteur est pose EXPLICITEMENT au point d'appel (voir
 * {@link IDisjoncteurSortant}) : les annotations {@code @CircuitBreaker} de ce
 * depot sont inertes (aspects non tisses). Une instance par dependance, jamais
 * partagee.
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
                DependanceIndisponibleException::new,
                tauxDEchec, fenetre, appelsMinimum, attenteOuvert);
    }

    /**
     * Ce que le disjoncteur compte comme panne : seulement les 5xx et les echecs
     * de transport. Un 4xx dit que NOTRE requete etait mauvaise, le fournisseur
     * est sain — ne pas l'ouvrir sur une suite de requetes invalides.
     */
    static boolean estUneIndisponibilite(Throwable erreur) {
        if (erreur instanceof WebClientResponseException http) {
            return http.getStatusCode().is5xxServerError();
        }
        return !(erreur instanceof IllegalArgumentException);
    }
}
