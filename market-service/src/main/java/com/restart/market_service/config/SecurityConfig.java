package com.restart.market_service.config;

import com.restart.commons.security.AutorisationInterne;
import com.restart.commons.security.DecodeurJwtDeLaPlateforme;
import com.restart.commons.security.CheminsPublics;
import org.springframework.beans.factory.annotation.Value;
import com.restart.market_service.constants.CheminsDuMarche;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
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
 * Securite WebFlux de market-service.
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
     * catalogue ouvert sans jeton ne saurait quoi montrer — et montrerait donc
     * soit tout, soit rien.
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
                        // L'ADMINISTRATION : la MODERATION de ce service.
                        //
                        // /admin/** porte la validation des boutiques, des
                        // produits et des avis — c'est-a-dire le pouvoir de
                        // publier au nom de la plateforme, et de lire les
                        // pieces justificatives d'un commercant.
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

                        // ===================================================
                        // LE CATALOGUE, CONSULTABLE SANS COMPTE
                        // ===================================================
                        //
                        // Decision du 2026-11-16. Un visiteur doit pouvoir
                        // parcourir les articles avant d'avoir un compte : c'est
                        // ce que font Amazon et Cdiscount, et sans cela
                        // l'accueil, la recherche, les rayons et la fiche
                        // produit restent VIDES pour qui n'est pas connecte.
                        //
                        // CE QUI RESTE FERME, ET C'EST DECLARE D'ABORD
                        //
                        // `/boutiques/moi/**` est l'espace du vendeur :
                        // son dossier, ses pieces justificatives, son catalogue,
                        // ses stocks. `boutiques/**` le couvrirait, et les
                        // matchers sont evalues DANS L'ORDRE — place apres, la
                        // regle fermee ne serait jamais atteinte, et le dossier
                        // d'un commercant deviendrait public. C'est la seule
                        // facon de se tromper ici, et elle est silencieuse.
                        //
                        // LA VISIBILITE N'EST PAS LEVEE POUR AUTANT
                        //
                        // market-service decide seul ce qu'il montre, depuis
                        // PorteeDuCatalogue. Sans jeton, la portee est la plus
                        // etroite qui existe : les articles PUBLIQUE et APPROUVE
                        // du pays par defaut, des boutiques APPROUVEE. Un
                        // anonyme ne voit donc jamais plus que le moindre compte
                        // connecte — on ne gagne rien en se deconnectant.
                        //
                        // Et un jeton PRESENTE sur ces chemins reste valide :
                        // JwtWebFilter ne court-circuite pas, il etablit
                        // l'authentification puis laisse l'autorisation
                        // trancher. Un professionnel garde donc sa portee
                        // elargie sur les memes URL.
                        //
                        // GET SEULEMENT. Un POST sur un avis engage une
                        // personne, et personne ne peut s'engager anonymement.
                        // Miroir des permitAll de la passerelle. Les deux
                        // listes decident de la meme chose dans deux services :
                        // si elles divergent, le symptome est un 401 ou un 403
                        // que rien ne rattache a un desaccord de configuration.
                        // LE PREFIXE `/market` FAIT PARTIE DU CHEMIN RECU.
                        //
                        // `CheminCible` ne retire que `/api/v1` : le service
                        // recoit `/market/produits`, et non `/produits`. Ecrire
                        // le chemin nu rendrait ces regles inertes — les chemins
                        // seraient publics a la passerelle et toujours fermes
                        // ici, soit un 401 que rien ne rattache a un desaccord
                        // de configuration. Les constantes de CheminsDuMarche
                        // sont la source.
                        .pathMatchers(CheminsDuMarche.BOUTIQUES + "/moi/**").authenticated()
                        .pathMatchers(HttpMethod.GET,
                                CheminsDuMarche.PRODUITS,
                                CheminsDuMarche.PRODUITS + "/**",
                                CheminsDuMarche.CATEGORIES,
                                CheminsDuMarche.MARQUES,
                                CheminsDuMarche.MARQUES + "/**",
                                CheminsDuMarche.RECHERCHES + "/**",
                                CheminsDuMarche.BOUTIQUES,
                                CheminsDuMarche.BOUTIQUES + "/**").permitAll()
                        // Tout le reste — la boite de reception et le flux temps
                        // reel — exige un porteur authentifie. Le filtrage par
                        // destinataire se fait ENSUITE, dans les requetes.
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
