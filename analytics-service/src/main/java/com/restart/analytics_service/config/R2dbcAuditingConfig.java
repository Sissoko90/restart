package com.restart.analytics_service.config;

import com.restart.analytics_service.entities.BaseEntity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.r2dbc.mapping.event.BeforeConvertCallback;
import reactor.core.publisher.Mono;

/**
 * Pose les horodatages d'audit avant chaque ecriture.
 *
 * <h2>Un rappel et non {@code @EnableR2dbcAuditing}</h2>
 *
 * Meme choix qu'order-service / delivery-service : {@code @CreatedDate} et
 * {@code @LastModifiedDate} exigent le contexte de mapping R2DBC, donc
 * l'auto-configuration complete — que les profils de test excluent. Le rappel
 * {@code BeforeConvertCallback} pose les horodatages sans ce contexte.
 *
 * <p>On NE calque PAS geo-service ici : geo assigne ses cles par l'appli
 * ({@code Persistable}). Ici les identifiants sont produits par la BASE
 * ({@code gen_random_uuid()}), donc {@code id} nul = ligne neuve, et aucun
 * {@code Persistable} n'est necessaire (voir {@link BaseEntity}).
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
