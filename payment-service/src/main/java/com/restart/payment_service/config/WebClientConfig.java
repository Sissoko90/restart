package com.restart.payment_service.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Le {@link WebClient} des appels sortants vers les fournisseurs de paiement
 * (Orange, etc.). Bean dédié pour que les tests puissent en fournir un bâti sur
 * un {@code ExchangeFunction} simulé — aucun appel réseau réel en test.
 *
 * <p>Pas d'URL de base ici : chaque fournisseur a la sienne (OAuth vs webpay),
 * injectée depuis la config. Seuls des réglages communs (taille de buffer) sont
 * posés.
 *
 * <p>On part de {@code WebClient.builder()} (fabrique statique) et NON d'un bean
 * {@code WebClient.Builder} injecté : Spring Boot 4 ne l'auto-configure plus, et
 * son absence faisait échouer le chargement du contexte (« No qualifying bean of
 * type WebClient$Builder »). Même constat que notification-service.
 */
@Configuration
public class WebClientConfig {

    @Bean
    public WebClient fournisseursWebClient() {
        return WebClient.builder()
                .codecs(c -> c.defaultCodecs().maxInMemorySize(256 * 1024))
                .build();
    }
}
