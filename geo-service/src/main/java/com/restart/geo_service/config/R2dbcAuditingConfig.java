package com.restart.geo_service.config;

import com.restart.geo_service.entities.Adresse;
import com.restart.geo_service.entities.Pays;
import com.restart.geo_service.entities.PaysNiveau;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.r2dbc.mapping.event.AfterConvertCallback;
import reactor.core.publisher.Mono;

/**
 * Marque « déjà persistée » toute entité relue depuis la base. Les clés primaires
 * étant assignées par l'application, sans ce rappel Spring Data R2DBC considérerait
 * chaque entité relue comme neuve et tenterait un INSERT en double (piège R2DBC,
 * sans erreur explicite).
 */
@Configuration
public class R2dbcAuditingConfig {

    @Bean
    public AfterConvertCallback<Pays> paysNotNew() {
        return (entity, table) -> {
            entity.markNotNew();
            return Mono.just(entity);
        };
    }

    @Bean
    public AfterConvertCallback<PaysNiveau> paysNiveauNotNew() {
        return (entity, table) -> {
            entity.markNotNew();
            return Mono.just(entity);
        };
    }

    @Bean
    public AfterConvertCallback<Adresse> adresseNotNew() {
        return (entity, table) -> {
            entity.markNotNew();
            return Mono.just(entity);
        };
    }
}
