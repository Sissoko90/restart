package com.restart.payment_service.config;

import com.restart.payment_service.entity.Payment;
import com.restart.payment_service.entity.PaymentProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.r2dbc.mapping.event.AfterConvertCallback;
import reactor.core.publisher.Mono;

/**
 * Marque « déjà persistée » toute entité relue : clés primaires assignées par
 * l'application, sinon Spring Data R2DBC tenterait un INSERT en double (piège
 * R2DBC classique, sans erreur explicite).
 */
@Configuration
public class R2dbcAuditingConfig {

    @Bean
    public AfterConvertCallback<PaymentProvider> paymentProviderNotNew() {
        return (entity, table) -> {
            entity.markNotNew();
            return Mono.just(entity);
        };
    }

    @Bean
    public AfterConvertCallback<Payment> paymentNotNew() {
        return (entity, table) -> {
            entity.markNotNew();
            return Mono.just(entity);
        };
    }
}
