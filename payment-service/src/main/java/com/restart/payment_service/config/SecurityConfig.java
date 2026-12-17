package com.restart.payment_service.config;

import com.restart.commons.security.AutorisationInterne;
import com.restart.commons.security.CheminsPublics;
import com.restart.payment_service.security.JwtAuthenticationWebFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;

/**
 * Sécurité WebFlux de payment-service. Le service n'est joignable qu'à travers
 * la passerelle (signature HMAC vérifiée par {@code GatewayAccessWebFilter}).
 * Le JWT identifie l'appelant et porte le rôle.
 *
 * <p>V1 : aucun chemin public spécifique (le webhook Orange public arrive en
 * V2). Seules les sondes, la page d'erreur et la doc via passerelle sont
 * ouvertes — comme les autres services de base.
 */
@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationWebFilter jwtAuthenticationWebFilter;

    private static final CheminsPublics CHEMINS_PUBLICS = CheminsPublics.sondes()
            .pageDErreur()
            .documentationViaPasserelle()
            .construire();

    @Bean
    public AutorisationInterne autorisationInterne(
            @Value("${security.internal-secret:}") String secretInterne) {
        return new AutorisationInterne(secretInterne);
    }

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http, AutorisationInterne autorisationInterne) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .headers(headers -> headers
                        .frameOptions(frame -> frame.mode(
                                org.springframework.security.web.server.header
                                        .XFrameOptionsServerHttpHeadersWriter.Mode.DENY))
                        .contentSecurityPolicy(csp -> csp
                                .policyDirectives("default-src 'self'; frame-ancestors 'none'; form-action 'self'"))
                )
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(CHEMINS_PUBLICS.motifsPermitAll()).permitAll()
                        // hasAnyRole ADMIN/SUPER_ADMIN : la hiérarchie de rôles
                        // n'est pas appliquée à authorizeExchange().hasRole(...)
                        // en Spring Security 7 réactif (même correctif que
                        // security-service / setting-service).
                        .pathMatchers("/actuator/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .pathMatchers("/admin/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .pathMatchers("/internal/**").access(autorisationInterne)
                        .anyExchange().authenticated()
                )
                .addFilterAt(jwtAuthenticationWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }
}
