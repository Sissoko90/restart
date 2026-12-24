package com.restart.delivery_service.config;

import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Le constructeur de WebClient.
 *
 * <p>{@code PROTOTYPE} : chaque client sortant reçoit le sien, donc un en-tête
 * posé par l'un ne contamine pas les appels de l'autre. Avec un singleton, le
 * secret interne ajouté par un client partirait vers toutes les dépendances.
 */
@Configuration
public class WebClientConfig {

    @Bean
    @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    public WebClient.Builder webClientBuilder() {
        return WebClient.builder();
    }
}
