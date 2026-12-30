package com.restart.analytics_service.config;

import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Scope;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Les deux constructeurs de {@code WebClient}.
 *
 * <h2>Celui qui equilibre, et celui qui ne l'est pas</h2>
 *
 * <ul>
 *   <li>Le {@code @Primary} ordinaire sert les appels a URL ABSOLUE : c'est lui
 *       qu'injecte {@link com.restart.analytics_service.client.ClientMarketStock}
 *       (meme patron qu'order-service, URL {@code market-service.url} + en-tete
 *       {@code X-Internal-Secret}).</li>
 *   <li>Le {@code @LoadBalanced} traite l'HOTE de l'URL comme un identifiant de
 *       service Consul : {@code http://setting-service/...} est resolu dans
 *       l'annuaire. Il sert le consentement et la federation de stats admin.</li>
 * </ul>
 *
 * <p><b>Prototype</b> et non singleton : un {@code WebClient.Builder} est
 * mutable ; partage, un {@code baseUrl} pose par un consommateur contaminerait
 * le suivant. C'est la portee que l'auto-configuration donne elle-meme a son
 * propre constructeur.
 */
@Configuration
public class WebClientConfig {

    /** Constructeur ordinaire : URL absolues, aucun passage par l'annuaire. */
    @Bean
    @Primary
    @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    public WebClient.Builder webClientBuilder() {
        return WebClient.builder();
    }

    /** Constructeur equilibre : l'hote est un identifiant de service Consul. */
    @Bean
    @LoadBalanced
    @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    public WebClient.Builder constructeurEquilibre() {
        return WebClient.builder();
    }
}
