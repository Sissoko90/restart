package com.restart.quotas_service.config;

import com.restart.commons.security.CheminsPublics;
import com.restart.quotas_service.security.JwtAuthenticationWebFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;

/**
 * Sécurité WebFlux de quotas-service.
 *
 * <p>Le service n'est joignable qu'à travers le Gateway (signature HMAC vérifiée par
 * {@code GatewayAccessWebFilter}, qui s'exécute avant cette chaîne). Le JWT identifie
 * ensuite l'appelant et porte le rôle.
 */
@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationWebFilter jwtAuthenticationWebFilter;

    /** Les memes chemins publics que le filtre d'acces. Voir CheminsPublics. */
    private static final CheminsPublics CHEMINS_PUBLICS = CheminsPublics.sondes()
            .pageDErreur()
            .documentationViaPasserelle()
            .construire();

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                // API sans état : aucune session, l'identité vient du JWT à chaque requête
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .headers(headers -> headers
                        .frameOptions(frame -> frame.mode(
                                org.springframework.security.web.server.header
                                        .XFrameOptionsServerHttpHeadersWriter.Mode.DENY))
                        .contentSecurityPolicy(csp -> csp
                                .policyDirectives("default-src 'self'; frame-ancestors 'none'; form-action 'self'"))
                )
                .authorizeExchange(exchanges -> exchanges
                        // Les chemins publics viennent de la MEME source que le
                        // filtre d'acces (CheminsPublics, platform-commons) : un
                        // chemin n'est joignable que s'il franchit les DEUX
                        // couches, et deux listes tenues separement se
                        // contredisent en silence.
                        //
                        // La documentation OpenAPI y figure, et c'est voulu :
                        // signature de passerelle EXIGEE, jeton non. Permettre ici
                        // n'ouvre rien tant que le filtre d'acces exige la
                        // signature — l'attaquer sur le port du service en direct
                        // echoue. C'est cette asymetrie qui fait de la passerelle
                        // la seule porte, en entree comme en sortie.
                        //
                        // `/api-docs/**`, alias springfox, n'a pas ete repris : la
                        // plateforme emploie springdoc, rien ne le sert.
                        .pathMatchers(CHEMINS_PUBLICS.motifsPermitAll()).permitAll()
                        .pathMatchers("/actuator/**").hasRole("ADMIN")
                        .pathMatchers("/admin/**").hasRole("ADMIN")
                        // H5 : CONSOMMER/LIBERER un quota est une operation de
                        // SERVICE, pas une action de l'utilisateur sur lui-meme.
                        // Avant, `anyExchange().authenticated()` + le guard « soi
                        // ou admin/service » laissaient un utilisateur appeler
                        // `release` sur SON quota et le remettre a zero a volonte :
                        // le plafond de son palier devenait fictif. La LECTURE
                        // (GET /{id}, /{id}/check) lui reste ouverte.
                        .pathMatchers(org.springframework.http.HttpMethod.POST,
                                "/quotas/*/consume", "/quotas/*/release")
                        .hasAnyRole("SERVICE", "ADMIN", "SUPER_ADMIN")
                        .anyExchange().authenticated()
                )
                .addFilterAt(jwtAuthenticationWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }
}
