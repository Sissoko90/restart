package com.abdatytch.commons.security;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.PropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import com.abdatytch.commons.totp.TotpService;
import com.abdatytch.commons.totp.TotpServiceImpl;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Auto-configuration du socle sécurité partagé.
 *
 * <p>Déclare {@link JwksKeyProvider} et {@link HMACSignatureUtil} dès que
 * {@code platform-commons} est au classpath, sans que chaque service ait à les
 * redéclarer. {@code @ConditionalOnMissingBean} laisse un service fournir sa propre
 * implémentation s'il en a besoin.
 *
 * <p>{@code @EnableScheduling} est activé ici parce que {@link JwksKeyProvider} porte
 * un {@code @Scheduled} de rafraîchissement : sans cela, les clés ne sont chargées
 * qu'au démarrage et la rotation de clés casse silencieusement l'authentification
 * (c'était le cas de gateway-service et user-service, qui n'activaient pas
 * l'ordonnancement).
 *
 * <p>Le {@code WebClient.Builder} est récupéré via {@link ObjectProvider} avec repli
 * sur {@code WebClient.builder()} : une auto-configuration ne peut pas supposer que
 * {@code WebClientAutoConfiguration} a déjà été traitée au moment où elle s'exécute.
 *
 * <p>Un service qui est lui-même l'autorité de signature (interface-service) n'a pas
 * à consommer de JWKS : il pose {@code jwt.jwks.enabled: false}.
 *
 * <p>Les valeurs par défaut sont chargées depuis
 * {@code platform-commons-defaults.properties} plutôt qu'écrites dans des
 * annotations {@code @Value} : aucune adresse ne figure ainsi en dur dans le code
 * Java. Un {@code @PropertySource} a une précédence inférieure à
 * {@code application.yml}, donc la configuration d'un service les remplace
 * toujours.
 */
@AutoConfiguration
@EnableScheduling
@ConditionalOnClass(WebClient.class)
@PropertySource("classpath:platform-commons-defaults.properties")
public class PlatformSecurityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(name = "jwt.jwks.enabled", havingValue = "true", matchIfMissing = true)
    public JwksKeyProvider jwksKeyProvider(ObjectProvider<WebClient.Builder> webClientBuilder) {
        return new JwksKeyProvider(webClientBuilder.getIfAvailable(WebClient::builder));
    }

    @Bean
    @ConditionalOnMissingBean
    public HMACSignatureUtil hmacSignatureUtil() {
        return new HMACSignatureUtil();
    }

    /**
     * La hierarchie des roles d'administration, partagee par TOUS les services.
     *
     * <p>{@code ROLE_SUPER_ADMIN} implique {@code ROLE_ADMIN} : un
     * super-administrateur passe donc partout ou un administrateur passe, sans
     * qu'on ait a reecrire {@code hasRole("ADMIN")} en
     * {@code hasAnyRole("ADMIN","SUPER_ADMIN")} dans les 11 services. Spring
     * Security 6.3+ applique automatiquement un bean {@link RoleHierarchy} aux
     * regles {@code authorizeExchange().hasRole(...)}, servlet comme reactif.
     *
     * <p>C'etait le chainon manquant : le compte SUPER_ADMIN (auth-service)
     * portait {@code ROLE_SUPER_ADMIN} seul, et chaque endpoint garde par
     * {@code hasRole("ADMIN")} le refusait par 403 — la console super-admin
     * voyait les rubriques admin mais chaque appel echouait.
     *
     * <p>{@code @ConditionalOnMissingBean} : un service qui a besoin d'une
     * hierarchie differente la fournit, celle-ci ne s'impose pas.
     */
    @Bean
    @ConditionalOnMissingBean
    public RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.withDefaultRolePrefix()
                .role("SUPER_ADMIN").implies("ADMIN")
                .build();
    }

    /**
     * Second facteur TOTP, disponible pour tout service protegeant un acces
     * privilegie.
     */
    @Bean
    @ConditionalOnMissingBean
    public TotpService totpService() {
        return new TotpServiceImpl();
    }
}
