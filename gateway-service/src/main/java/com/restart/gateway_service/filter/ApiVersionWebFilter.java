package com.restart.gateway_service.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Version d'API dans le chemin : validée au bord, puis EFFACÉE pour l'aval.
 *
 * <h2>Ce que ce filtre fait, et pourquoi en un seul endroit</h2>
 *
 * Une requête publique porte sa version dans le chemin : {@code /api/v{N}/...}.
 * Ce filtre est le SEUL endroit qui la connaît. Il :
 *
 * <ol>
 *   <li><b>valide</b> {@code N} contre l'intervalle pris en charge
 *       (configurable, {@code gateway.api.version.min-supported} /
 *       {@code max-supported}). Hors intervalle → 404 ; chemin mal formé → 400 ;</li>
 *   <li><b>expose</b> la version résolue dans un attribut d'échange
 *       ({@link #API_VERSION_ATTRIBUTE}), que {@code GatewayRoutesConfig} relit
 *       pour la retransmettre au service dans l'en-tête {@code X-API-Version} ;</li>
 *   <li><b>normalise</b> le chemin vers la version CANONIQUE {@code /api/v1/...}
 *       avant de poursuivre la chaîne.</li>
 * </ol>
 *
 * <h2>Pourquoi normaliser vers {@code /api/v1}</h2>
 *
 * Tout l'aval — la signature HMAC ({@code GatewaySignatureFilter}), le routage
 * ({@code GatewayRoutesConfig}), la transformation de chemin ({@code CheminCible})
 * et les règles de sécurité — est écrit pour {@code /api/v1}. En ramenant toute
 * version sur {@code /api/v1} AVANT eux, on n'a RIEN à leur apprendre : ils
 * voient exactement le chemin d'aujourd'hui, la signature porte le même chemin
 * qu'aujourd'hui, et {@code RoutageCoherentTest} reste valable tel quel. La
 * version ne survit que dans l'attribut, puis dans l'en-tête — jamais dans le
 * chemin signé. C'est ce qui rend l'ajout d'une v2 sûr : il ne touche pas au
 * code critique de signature.
 *
 * <p>Ce filtre doit donc s'exécuter AVANT {@code GatewaySignatureFilter}
 * ({@code HIGHEST_PRECEDENCE + 10}) : d'où un bean de la chaîne EXTERNE à
 * {@code HIGHEST_PRECEDENCE + 2}, et non plus un filtre interne à la chaîne de
 * sécurité (qui, elle, s'exécute à {@code + 100}, après la signature).
 *
 * <h2>Comment un service sert une v2</h2>
 *
 * Le service reçoit le chemin SANS version (comme aujourd'hui) plus l'en-tête
 * {@code X-API-Version}. Pour servir une v2 d'un endpoint, il lit cet en-tête —
 * {@code @RequestHeader(value = "X-API-Version", defaultValue = "1") int version}
 * — et branche le comportement, ou expose un gestionnaire dédié. Désactiver la
 * v1 d'un endpoint se fait côté service (le gestionnaire v1 refuse ou disparaît)
 * ou, pour toute la plateforme, en montant {@code min-supported}. Activer la v2
 * à la passerelle : monter {@code max-supported} à 2.
 *
 * <h2>Le défaut historique conservé</h2>
 *
 * Le motif borne le nombre de chiffres à trois : {@code /api/v(\d{1,3})}. Avec
 * {@code \\d+}, {@code /api/v99999999999999999999/x} produisait un groupe de
 * vingt chiffres et {@code Integer.parseInt} levait une
 * {@code NumberFormatException} non rattrapée — un 500 sur une entrée que
 * l'appelant contrôle entièrement. Trois chiffres laissent mille versions.
 */
@Component
public class ApiVersionWebFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(ApiVersionWebFilter.class);

    /**
     * Attribut d'échange portant la version résolue (Integer). Lu par
     * {@code GatewayRoutesConfig} pour poser l'en-tête {@code X-API-Version}.
     */
    public static final String API_VERSION_ATTRIBUTE = "com.restart.gateway.apiVersion";

    /** Version sur laquelle tout chemin est ramené avant l'aval. */
    private static final int VERSION_CANONIQUE = 1;

    private static final Pattern API_VERSION_PATTERN = Pattern.compile("/api/v(\\d{1,3})/.*");
    private static final String PREFIXE = "/api/v";

    private final int versionMin;
    private final int versionMax;

    public ApiVersionWebFilter(
            @Value("${gateway.api.version.min-supported:1}") int versionMin,
            @Value("${gateway.api.version.max-supported:1}") int versionMax) {
        this.versionMin = versionMin;
        this.versionMax = versionMax;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();

        // Hors /api/v (actuator, Swagger, /.well-known, /dev/erasure…) : non concerné.
        if (!path.startsWith(PREFIXE)) {
            return chain.filter(exchange);
        }

        Matcher matcher = API_VERSION_PATTERN.matcher(path);
        if (!matcher.matches()) {
            log.warn("Chemin d'API mal formé : {}", path);
            exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
            return exchange.getResponse().setComplete();
        }

        int version = Integer.parseInt(matcher.group(1));
        if (version < versionMin || version > versionMax) {
            log.warn("Version d'API non prise en charge : v{} (prise en charge : v{}-v{})",
                    version, versionMin, versionMax);
            exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return exchange.getResponse().setComplete();
        }

        // La version résolue voyage en ATTRIBUT (jamais dans le chemin signé).
        exchange.getAttributes().put(API_VERSION_ATTRIBUTE, version);

        if (version == VERSION_CANONIQUE) {
            // Déjà canonique : rien à réécrire, l'aval voit le chemin d'aujourd'hui.
            return chain.filter(exchange);
        }

        // Normalisation : /api/v{N}/reste -> /api/v1/reste. La query est
        // préservée par le builder (il ne remplace que le composant chemin).
        String reste = path.substring(PREFIXE.length() + matcher.group(1).length());
        String canonique = PREFIXE + VERSION_CANONIQUE + reste;
        log.debug("Version v{} normalisée vers {} (chemin signé inchangé)", version, canonique);

        ServerWebExchange mute = exchange.mutate()
                .request(builder -> builder.path(canonique))
                .build();
        return chain.filter(mute);
    }

    /**
     * AVANT {@code GatewaySignatureFilter} ({@code HIGHEST_PRECEDENCE + 10}) :
     * la normalisation doit avoir eu lieu quand la signature est calculée, sinon
     * elle porterait sur {@code /api/v2/...} que l'aval ne connaît pas.
     */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }
}
