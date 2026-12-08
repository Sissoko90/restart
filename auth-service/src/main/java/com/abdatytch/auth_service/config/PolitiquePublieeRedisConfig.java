package com.abdatytch.auth_service.config;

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
 * Lecture de la politique PUBLIEE par security-service, en Redis <b>DB0</b>.
 *
 * <h2>Pourquoi une fabrique dediee, et non {@code reactiveRedisTemplate}</h2>
 *
 * security-service publie {@code security:politique} dans sa base par defaut,
 * DB0 (il ne configure aucun {@code database}). auth-service lit aujourd'hui
 * DB0 lui aussi (il n'en configure pas non plus), donc son
 * {@code reactiveRedisTemplate} autoconfigure y pointe deja. Mais la convention
 * du depot destine une base par service (0=gateway, 1=auth, 2=user,
 * 3=interface) : si auth-service etait un jour deplace sur sa base dediee, lire
 * la politique via son template par defaut la chercherait dans la mauvaise base
 * — vide — et le verrouillage reviendrait silencieusement a sa valeur de
 * configuration. C'est exactement la panne qui a rendu la maintenance et le
 * geo-blocage inoperants (lus en DB3 au lieu de DB0). On DECOUPLE donc la
 * lecture de la politique de la base propre d'auth-service : ce template est
 * epingle sur DB0, la ou security ECRIT, par une propriete dediee
 * ({@code auth.security-published.redis-database}, defaut 0 — surtout PAS
 * {@code spring.data.redis.database}).
 *
 * <h2>Pourquoi la fabrique n'est pas un bean</h2>
 *
 * Declarer un {@code RedisConnectionFactory} comme bean ferait reculer
 * l'autoconfiguration Redis de Spring Boot ({@code @ConditionalOnMissingBean}),
 * qui alimente le {@code reactiveRedisTemplate} existant, le cache et la
 * liste noire de jetons. On construit donc la fabrique DANS la methode, sans
 * l'exposer : l'autoconfig reste intacte, et ce template vit a cote sans
 * collision d'injection. Son cycle de vie est tenu a la main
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
            @Value("${auth.security-published.redis-database:0}") int database) {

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
