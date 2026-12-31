package com.restart.order_service.config;

import com.restart.commons.security.AutorisationInterne;
import com.restart.commons.security.DecodeurJwtDeLaPlateforme;
import com.restart.commons.security.CheminsPublics;
import com.restart.order_service.constants.CheminsDesCommandes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Securite WebFlux de order-service.
 *
 * <p>Le service n'est joignable qu'a travers la passerelle : la signature HMAC
 * est verifiee par {@code GatewayAccessWebFilter}, qui s'execute AVANT cette
 * chaine ({@code HIGHEST_PRECEDENCE + 10} contre {@code -100}). Le jeton
 * identifie ensuite l'appelant et porte son role.
 *
 * <h2>Les chemins publics viennent de la MEME source que le filtre d'acces</h2>
 *
 * {@code CheminsPublics} de platform-commons. Deux listes tenues separement se
 * contredisent en silence : ce depot en avait cinq, divergentes, et trois
 * defauts de la meme famille en sont sortis — un controle qui designe plus
 * large que son intention.
 */
@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
public class SecurityConfig {

    /**
     * Les chemins que ce service sert SANS jeton.
     *
     * <h3>Le catalogue n'en fait PAS partie, et c'est le coeur du sujet</h3>
     *
     * On pourrait croire qu'une vitrine est publique. Elle ne l'est pas ici :
     * ce qu'une personne voit depend de SON pays et de sa qualite de
     * professionnel, donc il faut savoir qui elle est pour lui repondre. Un
     * panier ou une commande n'ont AUCUN sens sans porteur : ils appartiennent
     * a quelqu'un. Il n'y a donc rien a ouvrir ici, contrairement au catalogue
     * de market-service ou la question se posait.
     *
     * <p>Ne restent publiques que les sondes, la page d'erreur, et la
     * documentation OpenAPI via la passerelle.
     */
    private static final CheminsPublics CHEMINS_PUBLICS = CheminsPublics.sondes()
            .pageDErreur()
            .documentationViaPasserelle()
            .construire();

    /**
     * La regle d'autorisation des appels inter-services.
     *
     * <p>Le mecanisme vit dans platform-commons, le {@code @Bean} ici : ce
     * module ne scanne pas {@code com.restart.commons}, et un
     * {@code @Component} y serait inerte. Meme partage que pour
     * {@code DisjoncteurSortant}.
     *
     * <p>Defaut vide, et non absence de defaut : la politique du projet interdit
     * de refuser le demarrage faute d'une variable. Sans secret,
     * {@link AutorisationInterne} refuse chaque appel et le journalise — ferme a
     * la requete, pas au demarrage.
     */
    @Bean
    public AutorisationInterne autorisationInterne(
            @Value("${security.internal-secret:}") String secretInterne) {
        return new AutorisationInterne(secretInterne);
    }

    /**
     * Le decodeur de jetons.
     *
     * <h3>Declare ICI parce qu'aucune ligne de configuration ne suffit</h3>
     *
     * {@code issuer-uri} faisait valider le claim {@code iss} contre une URL,
     * alors que l'autorite de ce depot emet {@code iss: interface-service} —
     * un NOM. Resultat : TOUS les jetons refuses, avec « The iss claim is not
     * valid ». Le retirer sans rien mettre a la place aurait supprime la
     * verification de l'emetteur, ce qui est pire.
     *
     * <p>{@link DecodeurJwtDeLaPlateforme} verifie la signature par le JWKS,
     * les horodatages avec la tolerance d'horloge de Spring, et l'emetteur par
     * son nom. Il vit dans platform-commons : deux services en avaient besoin
     * le meme jour.
     */
    @Bean
    public ReactiveJwtDecoder reactiveJwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwks,
            @Value("${jwt.issuer:interface-service}") String emetteur) {
        return DecodeurJwtDeLaPlateforme.avecEmetteur(jwks, emetteur);
    }

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http, AutorisationInterne autorisationInterne) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                // API sans etat : aucune session, l'identite vient du jeton a
                // chaque requete.
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .headers(headers -> headers
                        .frameOptions(frame -> frame.mode(
                                org.springframework.security.web.server.header
                                        .XFrameOptionsServerHttpHeadersWriter.Mode.DENY))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; frame-ancestors 'none'; form-action 'self'"))
                )
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(CHEMINS_PUBLICS.motifsPermitAll()).permitAll()
                        // Les codes promo AFFICHES A L'ACCUEIL sont publics :
                        // un visiteur sans compte doit pouvoir les voir. GET
                        // seulement, chemin exact. Miroir du permitAll de la
                        // passerelle : si les deux divergent, le symptome est un
                        // 401 que rien ne rattache a un desaccord de config.
                        .pathMatchers(HttpMethod.GET, CheminsDesCommandes.PROMOTIONS + "/publiques")
                        .permitAll()
                        // Actuator au-dela des sondes : reserve a l'administration.
                        // `/actuator/prometheus` figure dans les sondes, pour que
                        // la collecte fonctionne sans role.
                        .pathMatchers("/actuator/**").hasRole("ADMIN")
                        // Les appels de SERVICE A SERVICE.
                        //
                        // Ce matcher exigeait hasAnyRole("SERVICE", "ADMIN"), et
                        // c'etait FAUX. Releve sur tout le depot :
                        // JWT_CLAIM_SERVICE_ROLE, JWT_SERVICE_SUBJECT et
                        // JWT_TYPE_SERVICE sont declares dans les constantes
                        // d'auth-service et utilises NULLE PART. Aucun code
                        // n'emet de jeton portant le role SERVICE, donc cette
                        // regle exigeait un jeton que personne ne delivre et
                        // aurait refuse tout appel inter-services.
                        //
                        // Un appel de service ne porte pas de jeton
                        // d'utilisateur — il n'agit pour personne. Ce qui
                        // l'authentifie est le secret partage, compare a temps
                        // constant par AutorisationInterne.
                        .pathMatchers("/internal/**").access(autorisationInterne)
                        // L'ADMINISTRATION : l'ARBITRAGE de ce service.
                        //
                        // /admin/** porte le constat d'encaissement, le constat
                        // de livraison, l'annulation, et surtout l'arbitrage
                        // des retours — c'est-a-dire le pouvoir d'imposer un
                        // remboursement a une boutique et de decider quand une
                        // boutique est payable.
                        //
                        // C'est la surface la plus sensible de la plateforme
                        // apres l'authentification : elle engage de l'argent.
                        //
                        // La regle est ICI et pas seulement en @PreAuthorize.
                        // Ce depot a deja trouve trente-trois @PreAuthorize
                        // rendues inertes par l'absence de l'annotation qui les
                        // active : reposer sur elles seules, c'est reposer sur
                        // la couche qui a deja disparu une fois.
                        //
                        // AVANT anyExchange, et c'est obligatoire : les
                        // matchers sont evalues dans l'ordre, donc place
                        // apres, ce controle ne serait jamais atteint.
                        .pathMatchers("/admin/**").hasRole("ADMIN")
                        // Tout le reste — panier, commandes, vue boutique —
                        // exige un porteur authentifie. Le filtrage par
                        // PROPRIETAIRE se fait ensuite, dans les services :
                        // l'acheteur ne voit que ses commandes, la boutique que
                        // les siennes, et un refus rend 404 et non 403.
                        .anyExchange().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(convertisseurDeRoles())))
                .build();
    }

    /**
     * Lit le claim {@code roles}, que le convertisseur par defaut ignore.
     *
     * <h3>Le defaut que cela evite</h3>
     *
     * Le convertisseur par defaut de Spring Security lit {@code scope} ou
     * {@code scp} et prefixe {@code SCOPE_} : il ne produit <b>jamais</b> de
     * {@code ROLE_*}. Les jetons de cette plateforme portent un claim
     * {@code roles}, donc sans ce convertisseur tout {@code hasRole(...)}
     * refuserait — y compris pour un administrateur legitime, et avec un 403 qui
     * ne mentionne aucun role.
     *
     * <p>Meme correction que celle apportee a interface-service.
     *
     * <h3>Le prefixe n'est ajoute que s'il manque</h3>
     *
     * {@code UserRole.expand()} d'auth-service rend deja des valeurs comme
     * {@code ROLE_ADMIN}. Prefixer aveuglement donnerait
     * {@code ROLE_ROLE_ADMIN}, qui ne correspond a aucune regle.
     */
    private Converter<Jwt, Mono<AbstractAuthenticationToken>> convertisseurDeRoles() {
        var converti = new org.springframework.security.oauth2.server.resource
                .authentication.JwtAuthenticationConverter();
        converti.setJwtGrantedAuthoritiesConverter(SecurityConfig::habilitations);
        return new ReactiveJwtAuthenticationConverterAdapter(converti);
    }

    private static Collection<org.springframework.security.core.GrantedAuthority>
            habilitations(Jwt jeton) {
        Collection<org.springframework.security.core.GrantedAuthority> habilitations =
                new ArrayList<>();

        Object brut = jeton.getClaim("roles");
        List<String> roles;
        if (brut instanceof String unique) {
            // Le claim peut etre une CHAINE ou une LISTE selon l'emetteur.
            // N'en traiter qu'une forme refuserait la moitie des jetons.
            roles = List.of(unique.split("[,\\s]+"));
        } else if (brut instanceof Collection<?> plusieurs) {
            roles = plusieurs.stream().map(String::valueOf).toList();
        } else {
            roles = List.of();
        }

        for (String role : roles) {
            if (role == null || role.isBlank()) {
                continue;
            }
            String nettoye = role.trim();
            habilitations.add(new SimpleGrantedAuthority(
                    nettoye.startsWith("ROLE_") ? nettoye : "ROLE_" + nettoye));
        }
        return habilitations;
    }

    /**
     * Pour les tests : construit le jeton d'authentification comme la chaine le
     * ferait.
     */
    public static JwtAuthenticationToken jetonDAuthentification(Jwt jeton) {
        return new JwtAuthenticationToken(jeton, habilitations(jeton));
    }
}
