package com.restart.geo_service.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.context.scope.refresh.RefreshScopeRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Garde-fou : une clé de TUILES ne doit jamais être la même qu'une clé de
 * GÉOCODEUR.
 *
 * <p>Les tuiles sont téléchargées par le navigateur : leur clé y est forcément
 * exposée (on la protège par restriction de referrer/domaine, pas en la
 * cachant). La clé du géocodeur, elle, reste au serveur (geo-service fait
 * proxy). Si l'exploitant pose la MÊME clé aux deux usages, la clé « serveur »
 * se retrouve publiée via les tuiles — la protection du géocodeur tombe sans que
 * rien ne le signale.
 *
 * <p>On refuse donc cette configuration, bruyamment, à deux moments :
 * <ul>
 *   <li>au DÉMARRAGE ({@code @PostConstruct}) : le contexte ne démarre pas, la
 *       mauvaise config ne part jamais en service ;</li>
 *   <li>à chaque {@code /actuator/refresh} ({@code RefreshScopeRefreshedEvent}) :
 *       une collision introduite à chaud fait échouer le rafraîchissement, au
 *       lieu de passer en silence.</li>
 * </ul>
 *
 * <p>On lit l'{@link Environment} au moment du contrôle (et non des champs
 * {@code @Value} figés) pour voir la valeur COURANTE, y compris après un
 * rechargement. Le bean est volontairement eager et hors {@code @RefreshScope} :
 * il doit s'exécuter au démarrage, pas au premier accès.
 */
@Component
public class ValidationClesCarte {

    private static final Logger log = LoggerFactory.getLogger(ValidationClesCarte.class);

    private final Environment env;

    public ValidationClesCarte(Environment env) {
        this.env = env;
    }

    @PostConstruct
    void auDemarrage() {
        valider();
    }

    @EventListener(RefreshScopeRefreshedEvent.class)
    void auRafraichissement() {
        valider();
    }

    private void valider() {
        verifier("maptiler",
                env.getProperty("carte.maptiler-cle", ""),
                env.getProperty("geocodage.maptiler-cle", ""));
        verifier("google",
                env.getProperty("carte.google-cle", ""),
                env.getProperty("geocodage.google-cle", ""));
    }

    private void verifier(String fournisseur, String cleTuiles, String cleGeocodeur) {
        String tuiles = cleTuiles == null ? "" : cleTuiles.trim();
        String geo = cleGeocodeur == null ? "" : cleGeocodeur.trim();
        if (!tuiles.isBlank() && tuiles.equals(geo)) {
            throw new IllegalStateException(
                    "Clé " + fournisseur + " identique pour les tuiles (carte." + fournisseur
                            + "-cle) et le géocodeur (geocodage." + fournisseur + "-cle) : la clé "
                            + "de tuiles est exposée au navigateur, elle ne doit pas servir aussi "
                            + "au géocodage. Utilisez deux clés distinctes, restreintes séparément.");
        }
        log.debug("Validation clés {} : pas de partage tuiles/géocodeur", fournisseur);
    }
}
