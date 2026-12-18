package com.restart.interface_service.config;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Lecture de la politique PUBLIÉE par security-service, en Redis <b>DB0</b>.
 *
 * <h2>Pourquoi une fabrique dédiée</h2>
 *
 * interface-service a sa propre base Redis, <b>DB3</b> (révocations de jetons,
 * sessions), et tous ses templates y pointent. security-service publie
 * {@code security:politique} dans sa base par défaut <b>DB0</b>. Lire la
 * politique via les templates DB3 d'interface rendrait un hash vide — la panne
 * silencieuse qui a frappé la maintenance et le géo-blocage. Ce template est
 * donc épinglé sur DB0 par une propriété dédiée
 * ({@code interface.security-published.redis-database}, défaut 0 — surtout PAS
 * {@code spring.data.redis.database}, qui vaut 3 ici).
 *
 * <h2>Pourquoi la fabrique n'est pas un bean</h2>
 *
 * Elle est construite DANS la méthode, sans être exposée : on ne touche pas aux
 * beans {@code @Primary} existants (factory DB3, {@code reactiveStringRedisTemplate}),
 * donc aucune ambiguïté d'injection. Cycle de vie tenu à la main
 * ({@link #destroy()}).
 */
@Configuration
public class PolitiquePublieeRedisConfig implements DisposableBean {

    private LettuceConnectionFactory fabrique;

    @Bean("securityPublishedRedisTemplate")
    public ReactiveRedisTemplate<String, String> securityPublishedRedisTemplate(
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port,
            @Value("${spring.data.redis.password:}") String password,
            @Value("${interface.security-published.redis-database:0}") int database) {

        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(host, port);
        configuration.setDatabase(database);
        if (password != null && !password.isBlank()) {
            configuration.setPassword(password);
        }
        this.fabrique = new LettuceConnectionFactory(configuration);
        this.fabrique.afterPropertiesSet();

        StringRedisSerializer serialiseur = new StringRedisSerializer();
        RedisSerializationContext<String, String> contexte =
                RedisSerializationContext.<String, String>newSerializationContext(serialiseur)
                        .key(serialiseur)
                        .value(serialiseur)
                        .hashKey(serialiseur)
                        .hashValue(serialiseur)
                        .build();
        return new ReactiveRedisTemplate<>(this.fabrique, contexte);
    }

    @Override
    public void destroy() {
        if (fabrique != null) {
            fabrique.destroy();
        }
    }
}
