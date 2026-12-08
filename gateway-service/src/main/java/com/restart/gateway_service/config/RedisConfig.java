package com.abdatytch.gateway_service.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Connexions Redis du Gateway.
 *
 * <p>Deux espaces distincts, délibérément :
 * <ul>
 *   <li>la base <b>propre au Gateway</b> ({@code spring.data.redis.database}, 0
 *       par défaut) : compteurs de rate limiting — des données éphémères dont le
 *       Gateway est le seul propriétaire ;</li>
 *   <li>la base de <b>sécurité partagée</b>, écrite par interface-service (la
 *       console d'administration et l'autorité JWT) et seulement lue ici :
 *       révocations de jetons et liste noire d'IP.</li>
 * </ul>
 *
 * <p>La seconde existe parce que ces décisions sont prises ailleurs qu'au
 * Gateway. Auparavant chaque service écrivait dans sa propre base, sous son
 * propre nom de clé : bloquer une IP depuis la console d'administration
 * n'avait aucun effet sur le trafic entrant, et une révocation de jeton non
 * plus. Les deux écrivaient consciencieusement dans le vide.
 */
@Configuration
public class RedisConfig {

    private static RedisSerializationContext<String, String> stringContext() {
        StringRedisSerializer serializer = new StringRedisSerializer();
        return RedisSerializationContext.<String, String>newSerializationContext()
                .key(serializer)
                .value(serializer)
                .hashKey(serializer)
                .hashValue(serializer)
                .build();
    }

    /** Base propre au Gateway : compteurs de rate limiting. */
    @Bean
    public ReactiveRedisTemplate<String, String> reactiveRedisTemplate(
            @Qualifier("sharedSecurityRedisConnectionFactory")
            ReactiveRedisConnectionFactory connectionFactory) {
        // Qualifier EXPLICITE : depuis l'ajout de securityPublishedRedisConnectionFactory,
        // deux ReactiveRedisConnectionFactory coexistent et l'injection par type
        // echouait (le contexte ne demarrait plus). On fige donc la fabrique de ce
        // template sur celle qui etait deja utilisee de fait — comportement du
        // rate-limiting inchange. La lecture des cles publiees par security-service
        // (maintenance) passe, elle, par securityPublishedRedisTemplate (DB0).
        return new ReactiveRedisTemplate<>(connectionFactory, stringContext());
    }

    /**
     * Connexion à la base de sécurité partagée.
     *
     * <p>{@code gateway.shared-security.redis-database} doit rester aligné sur le
     * {@code spring.data.redis.database} d'interface-service. Un désalignement ne
     * provoque aucune erreur au démarrage — seulement des listes vides, donc des
     * contrôles qui ne bloquent plus rien. C'est précisément la panne silencieuse
     * qu'il faut surveiller ici.
     */
    // @Primary : Spring Boot autoconfigure des beans (reactiveStringRedisTemplate…)
    // qui exigent UNE seule ReactiveRedisConnectionFactory. Depuis qu'il en existe
    // deux (celle-ci + securityPublishedRedisConnectionFactory), il faut en designer
    // une par defaut. On choisit celle-ci car, avant l'ajout de la seconde, elle
    // etait la seule fabrique : le comportement par defaut reste donc identique.
    @Primary
    @Bean(destroyMethod = "destroy")
    public LettuceConnectionFactory sharedSecurityRedisConnectionFactory(
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port,
            @Value("${spring.data.redis.password:}") String password,
            @Value("${gateway.shared-security.redis-database:3}") int database) {

        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(host, port);
        configuration.setDatabase(database);
        if (password != null && !password.isBlank()) {
            configuration.setPassword(password);
        }

        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        return factory;
    }

    @Bean
    public ReactiveRedisTemplate<String, String> sharedSecurityRedisTemplate(
            LettuceConnectionFactory sharedSecurityRedisConnectionFactory) {
        return new ReactiveRedisTemplate<>(sharedSecurityRedisConnectionFactory, stringContext());
    }

    /**
     * Connexion aux cles PUBLIEES par security-service (base {@code DB0} :
     * {@code security:maintenance}, {@code security:politique}, pays refuses…).
     *
     * <h2>Le defaut corrige</h2>
     *
     * {@code reactiveRedisTemplate} etait cense pointer sur {@code DB0}
     * ({@code spring.data.redis.database}). Mais declarer le bean custom
     * {@code sharedSecurityRedisConnectionFactory} (un {@code RedisConnectionFactory})
     * fait RECULER l'autoconfiguration du factory par defaut
     * ({@code @ConditionalOnMissingBean}). Il ne reste alors qu'UN seul factory —
     * celui de {@code DB3} — que Spring injecte dans {@code reactiveRedisTemplate}.
     * Resultat mesure : les compteurs de rate-limiting atterrissaient en
     * {@code DB3}, et la maintenance comme la geolocalisation, publiees par
     * security-service en {@code DB0}, etaient LUES EN {@code DB3} — donc jamais
     * trouvees. Une coupure declaree ne coupait rien.
     *
     * <p>Ce factory EXPLICITE garantit la lecture en {@code DB0}, la ou
     * security-service ecrit. Il est dedie et nomme, donc aucune ambiguite
     * d'injection : {@code MaintenanceWebFilter} le recoit par son qualifier.
     */
    @Bean(destroyMethod = "destroy")
    public LettuceConnectionFactory securityPublishedRedisConnectionFactory(
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port,
            @Value("${spring.data.redis.password:}") String password,
            // PROPRIETE DEDIEE, defaut 0 — et surtout PAS `spring.data.redis.database`.
            // Mesure au MONITOR Redis : la base « propre » du gateway vaut 3 au
            // runtime (les compteurs de rate-limit y atterrissent), donc
            // `${spring.data.redis.database:0}` resolvait a 3. Or security-service
            // publie sa politique et ses fenetres de maintenance dans sa base par
            // defaut, DB0 (il ne configure aucun `database`). On fige donc 0 ici
            // pour lire la ou security ECRIT, independamment de la base du gateway.
            @Value("${gateway.security-published.redis-database:0}") int database) {

        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(host, port);
        configuration.setDatabase(database);
        if (password != null && !password.isBlank()) {
            configuration.setPassword(password);
        }
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        return factory;
    }

    @Bean
    public ReactiveRedisTemplate<String, String> securityPublishedRedisTemplate(
            // @Qualifier OBLIGATOIRE : sharedSecurityRedisConnectionFactory est
            // @Primary, et @Primary l'emporte sur le nom du parametre lors de
            // l'autowiring par type. Sans ce qualifier, ce template « DB0 » se
            // faisait injecter la fabrique DB3 (@Primary) — mesure au MONITOR :
            // le HGET partait sur [3]. Le qualifier force la fabrique DB0.
            @Qualifier("securityPublishedRedisConnectionFactory")
            LettuceConnectionFactory securityPublishedRedisConnectionFactory) {
        return new ReactiveRedisTemplate<>(securityPublishedRedisConnectionFactory, stringContext());
    }
}
