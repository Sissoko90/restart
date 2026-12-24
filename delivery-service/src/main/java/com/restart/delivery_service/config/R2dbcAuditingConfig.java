package com.restart.delivery_service.config;

import com.restart.delivery_service.entities.BaseEntity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.r2dbc.mapping.event.BeforeConvertCallback;
import reactor.core.publisher.Mono;

/**
 * Pose les horodatages d'audit avant chaque écriture.
 *
 * <p>Un rappel et non {@code @EnableR2dbcAuditing} : les annotations
 * {@code @CreatedDate}/{@code @LastModifiedDate} exigent l'auto-configuration de
 * mapping R2DBC complète, que les profils de test excluent. Même mécanisme que
 * order-service.
 */
@Configuration
public class R2dbcAuditingConfig {

    @Bean
    public BeforeConvertCallback<BaseEntity> horodatagesDaudit() {
        return (entite, table) -> {
            entite.preparerAvantEcriture();
            return Mono.just(entite);
        };
    }
}
