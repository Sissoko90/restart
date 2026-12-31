package com.restart.gateway_service.security;

import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Applique les SCOPES aux jetons « machine à machine », et à eux seuls.
 *
 * <h2>Ce que ce filtre protège</h2>
 *
 * Un jeton machine (flot client_credentials) est un jeton d'accès VALIDE : il
 * porte une signature correcte, une audience reconnue et {@code type=user}, si
 * bien que {@code JwtWebFilter} l'authentifie et que {@code anyExchange()
 * .authenticated()} le laisserait atteindre toute la surface authentifiée. Or un
 * système n'a aucune raison de parcourir l'API comme un utilisateur : il ne doit
 * toucher que les routes pour lesquelles un scope lui a été accordé.
 *
 * <p>Ce filtre comble exactement cet écart. Il s'exécute APRÈS
 * {@code JwtWebFilter} (ordre {@code AUTHENTICATION}), lit les claims que
 * celui-ci a déposés, et n'agit que si le claim {@code token_use} vaut
 * {@code machine}. Un jeton d'utilisateur ne porte pas ce claim : il traverse
 * sans être concerné, et le trafic existant n'est jamais affecté.
 *
 * <h2>Refus par défaut</h2>
 *
 * Pour un jeton machine, l'accès est refusé SAUF si une règle couvre la route
 * (méthode + chemin) et que le jeton porte le scope de cette règle. Une route
 * sans règle est donc fermée aux jetons machine — le choix sûr : on ouvre ce
 * qu'on déclare, on ne ferme pas ce qu'on oublie.
 */
public class ScopeMachineWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(ScopeMachineWebFilter.class);

    private static final String CLAIM_TOKEN_USE = "token_use";
    private static final String TOKEN_USE_MACHINE = "machine";
    private static final String CLAIM_SCOPE = "scope";

    private final List<ScopesMachineProperties.RegleScope> regles;

    public ScopeMachineWebFilter(ScopesMachineProperties proprietes) {
        this.regles = proprietes == null || proprietes.scopes() == null
                ? List.of()
                : List.copyOf(proprietes.scopes());
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        Object attribut = exchange.getAttribute(JwtWebFilter.VALIDATED_CLAIMS_ATTRIBUTE);
        if (!(attribut instanceof Claims claims)) {
            // Aucun jeton validé (chemin public, ou jeton absent/refusé) : ce
            // filtre n'a rien à dire. L'autorisation en aval tranchera.
            return chain.filter(exchange);
        }

        String tokenUse = lireChaine(claims, CLAIM_TOKEN_USE);
        if (!TOKEN_USE_MACHINE.equals(tokenUse)) {
            // Jeton d'utilisateur : jamais soumis aux scopes machine.
            return chain.filter(exchange);
        }

        ServerHttpRequest requete = exchange.getRequest();
        String chemin = requete.getPath().value();
        String methode = requete.getMethod().name();
        Set<String> scopesDuJeton = decouper(lireChaine(claims, CLAIM_SCOPE));

        if (autorise(methode, chemin, scopesDuJeton)) {
            return chain.filter(exchange);
        }

        log.warn("Jeton machine refusé sur {} {} — scopes portés {} insuffisants",
                methode, chemin, scopesDuJeton);
        return refuser(exchange);
    }

    /**
     * Vrai s'il existe une règle couvrant {@code methode}+{@code chemin} dont le
     * scope est porté par le jeton.
     */
    private boolean autorise(String methode, String chemin, Set<String> scopesDuJeton) {
        for (ScopesMachineProperties.RegleScope regle : regles) {
            if (methodeCorrespond(regle.methode(), methode)
                    && estLeSegment(chemin, regle.chemin())
                    && regle.scope() != null
                    && scopesDuJeton.contains(regle.scope())) {
                return true;
            }
        }
        return false;
    }

    private static boolean methodeCorrespond(String exigee, String reelle) {
        return exigee == null || exigee.isBlank() || exigee.equalsIgnoreCase(reelle);
    }

    /**
     * Le préfixe correspond-il à un segment entier du chemin ? Même règle que
     * {@code CheminCible.estLeSegment} : {@code /api/v1/market/produits} ne doit
     * pas correspondre à {@code /api/v1/market/produits-prives}.
     */
    private static boolean estLeSegment(String chemin, String prefixe) {
        if (prefixe == null || !chemin.startsWith(prefixe)) {
            return false;
        }
        return chemin.length() == prefixe.length() || chemin.charAt(prefixe.length()) == '/';
    }

    private static String lireChaine(Claims claims, String cle) {
        Object valeur = claims.get(cle);
        return valeur == null ? null : valeur.toString();
    }

    /** Découpe une liste de scopes séparés par des espaces. */
    private static Set<String> decouper(String brut) {
        Set<String> resultat = new HashSet<>();
        if (brut == null || brut.isBlank()) {
            return resultat;
        }
        for (String part : brut.trim().split("\\s+")) {
            if (!part.isBlank()) {
                resultat.add(part);
            }
        }
        return resultat;
    }

    /**
     * Refuse en 403 avec un corps OAuth2 ({@code insufficient_scope}, RFC 6750
     * §3.1). Corps écrit à la main pour ne dépendre d'aucun encodeur.
     */
    private Mono<Void> refuser(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] corps = ("{\"error\":\"insufficient_scope\",\"error_description\":"
                + "\"Le jeton ne porte pas le scope requis pour cette ressource\"}")
                .getBytes(StandardCharsets.UTF_8);
        DataBuffer tampon = exchange.getResponse().bufferFactory().wrap(corps);
        return exchange.getResponse().writeWith(Mono.just(tampon));
    }
}
