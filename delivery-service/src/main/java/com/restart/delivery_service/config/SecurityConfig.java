package com.restart.delivery_service.config;

import com.restart.commons.security.AutorisationInterne;
import com.restart.commons.security.CheminsPublics;
import com.restart.delivery_service.filter.JwtAuthenticationWebFilter;
import com.restart.delivery_service.filter.PartnerApiAuthWebFilter;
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
 * Sécurité WebFlux de delivery-service.
 *
 * <p>Joignable uniquement via la passerelle (signature HMAC vérifiée par
 * {@code GatewayAccessWebFilter} en amont ; routage par {@code gateway.produit.routes}).
 * Le JWT identifie l'appelant et porte le rôle. Le suivi d'une livraison est sous
 * {@code /deliveries/**} (authentifié) ; l'administration sous {@code /admin/**} ;
 * la création depuis order et les lectures interservices sous {@code /internal/**}
 * (secret partagé, pas de JWT).
 */
@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationWebFilter jwtAuthenticationWebFilter;
    private final PartnerApiAuthWebFilter partnerApiAuthWebFilter;

    private static final CheminsPublics CHEMINS_PUBLICS = CheminsPublics.sondes()
            .pageDErreur()
            .documentationViaPasserelle()
            .construire();

    /**
     * Autorisation des appels de service à service (secret partagé). Le mécanisme
     * vit dans platform-commons ; le bean ici (ce module ne scanne pas commons).
     */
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
                        // hasAnyRole(ADMIN,SUPER_ADMIN) : la hiérarchie de rôles n'est
                        // pas appliquée à authorizeExchange().hasRole(...) en Spring
                        // Security 7 réactif (un SUPER_ADMIN ne porte que son rôle).
                        .pathMatchers("/actuator/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .pathMatchers("/admin/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        // API machine-à-machine du partenaire : AUCUN JWT utilisateur.
                        // L'identité ROLE_PARTENAIRE est posée par PartnerApiAuthWebFilter
                        // (clé + secret) ; ce hasRole est le second verrou d'autorisation.
                        .pathMatchers("/partner/**").hasRole("PARTENAIRE")
                        // Création depuis order + lectures interservices : secret partagé.
                        .pathMatchers("/internal/**").access(autorisationInterne)
                        .anyExchange().authenticated()
                )
                .addFilterAt(jwtAuthenticationWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .addFilterAt(partnerApiAuthWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }
}
