package com.restart.analytics_service.config;

import com.restart.analytics_service.filter.JwtAuthenticationWebFilter;
import com.restart.commons.security.AutorisationInterne;
import com.restart.commons.security.CheminsPublics;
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
 * Securite WebFlux d'analytics-service.
 *
 * <p>Joignable uniquement via la passerelle (signature HMAC verifiee par
 * {@code GatewayAccessWebFilter} en amont). Le JWT identifie l'appelant et porte
 * le role.
 *
 * <ul>
 *   <li>{@code /analytics/events}, {@code /reco/**} : authentifie (la passerelle
 *       rend publique EN LECTURE {@code /reco/accueil} et {@code /reco/populaires},
 *       cote gateway) ;</li>
 *   <li>{@code /analytics/admin/**} : ADMIN / SUPER_ADMIN ;</li>
 *   <li>{@code /internal/**} : secret partage (export RGPD), pas de JWT.</li>
 * </ul>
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
            // Rails de recommandation lisibles en anonyme (meme patron que
            // /settings/banniere). La passerelle les declare publics ; le service
            // doit s'accorder, sinon un anonyme laisse passer par la passerelle se
            // heurterait a un 401 interne. L'identite, quand elle est presente, sert
            // a la revalidation de visibilite cote market. Le reste de /reco et
            // /analytics/events restent authentifies.
            .cheminExact("/reco/accueil")
            .cheminExact("/reco/populaires")
            .construire();

    /**
     * Autorisation des appels de service a service (secret partage). Le mecanisme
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
                        // hasAnyRole(ADMIN,SUPER_ADMIN) : la hierarchie de roles n'est
                        // pas appliquee a authorizeExchange().hasRole(...) en Spring
                        // Security 7 reactif (un SUPER_ADMIN ne porte que son role).
                        .pathMatchers("/actuator/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        // Synthese admin : administration.
                        .pathMatchers("/analytics/admin/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        // Appels de service a service (export RGPD) : secret partage.
                        .pathMatchers("/internal/**").access(autorisationInterne)
                        .anyExchange().authenticated()
                )
                .addFilterAt(jwtAuthenticationWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }
}
