package com.restart.geo_service.config;

import com.restart.commons.resilience.DisjoncteurSortant;
import com.restart.commons.resilience.IDisjoncteurSortant;
import com.restart.geo_service.exception.DependanceIndisponibleException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Le disjoncteur des appels sortants de geo-service (aujourd'hui : le moteur de
 * routage Valhalla). Le mécanisme vit dans platform-commons ; le bean est déclaré
 * ici car ce module ne scanne pas le commun.
 *
 * <p>Le disjoncteur est posé EXPLICITEMENT au point d'appel (voir
 * {@link IDisjoncteurSortant}) : les annotations {@code @CircuitBreaker} de ce
 * dépôt sont inertes (aspects non tissés). Une instance par dépendance, jamais
 * partagée.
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
     * Ce que le disjoncteur compte comme panne.
     *
     * <p>Un 4xx du fournisseur dit que NOTRE requête était mauvaise : le
     * fournisseur a répondu, il est sain — ne pas l'ouvrir sur une suite de
     * requêtes invalides. On ne compte que les 5xx et les échecs de transport
     * (délai dépassé, connexion refusée). {@code IllegalArgumentException} est un
     * défaut d'usage local, pas une panne de dépendance.
     */
    static boolean estUneIndisponibilite(Throwable erreur) {
        if (erreur instanceof WebClientResponseException http) {
            return http.getStatusCode().is5xxServerError();
        }
        return !(erreur instanceof IllegalArgumentException);
    }
}
