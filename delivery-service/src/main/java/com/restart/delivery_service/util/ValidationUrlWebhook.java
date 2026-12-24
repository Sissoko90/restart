package com.restart.delivery_service.util;

import com.restart.delivery_service.exception.DeliveryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;

/**
 * Garde anti-SSRF des URL de rappel (webhooks). delivery va POSTer vers une
 * adresse FOURNIE par le partenaire : sans ce contrôle, un partenaire pourrait
 * faire appeler par delivery un service INTERNE (base, Consul, Redis, le point
 * de métadonnées cloud {@code 169.254.169.254}…) — une falsification de requête
 * côté serveur classique.
 *
 * <h2>Ce qu'on exige</h2>
 *
 * <ul>
 *   <li>schéma {@code https} exclusivement (jamais {@code http}, {@code file},
 *       {@code gopher}…) ;</li>
 *   <li>l'hôte RÉSOLU ne doit tomber sur AUCUNE adresse non publique : boucle
 *       locale, lien-local (dont le point de métadonnées), site-local / privée
 *       RFC 1918, adresse « toutes interfaces », multicast, ou unique-local IPv6
 *       ({@code fc00::/7}). On vérifie TOUTES les adresses résolues, pas la
 *       première — un nom peut en renvoyer plusieurs.</li>
 * </ul>
 *
 * <p>La résolution DNS est bloquante : elle tourne sur {@code boundedElastic},
 * jamais sur l'EventLoop. On valide à la CONFIGURATION (refus immédiat d'une URL
 * dangereuse) ET juste avant CHAQUE envoi (une entrée DNS peut avoir été
 * rebasculée vers une IP interne entre-temps).
 *
 * <p>Limite connue : la résolution faite ici et la connexion faite ensuite par
 * le client HTTP ne partagent pas le même verrou temporel (fenêtre de réassort
 * DNS résiduelle). Le client est par ailleurs configuré sans suivi de
 * redirection, pour qu'un 3xx ne redirige pas vers une cible interne.
 */
@Component
public class ValidationUrlWebhook {

    private static final Logger log = LoggerFactory.getLogger(ValidationUrlWebhook.class);

    /** Échoue (400) si l'URL n'est pas une cible externe https légitime. */
    public Mono<Void> exigerAutorisee(String url) {
        return Mono.fromCallable(() -> estAutorisee(url))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ok -> Boolean.TRUE.equals(ok)
                        ? Mono.empty()
                        : Mono.error(new DeliveryException(HttpStatus.BAD_REQUEST,
                                "URL de rappel non autorisée")));
    }

    /** Vrai si l'URL est https et résout uniquement vers des adresses publiques. */
    public boolean estAutorisee(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        final URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (uri.getScheme() == null || !uri.getScheme().equalsIgnoreCase("https")) {
            return false;
        }
        String hote = uri.getHost();
        if (hote == null || hote.isBlank()) {
            return false;
        }
        if (hote.startsWith("[") && hote.endsWith("]")) {
            hote = hote.substring(1, hote.length() - 1); // IPv6 littéral
        }
        try {
            InetAddress[] adresses = InetAddress.getAllByName(hote);
            if (adresses.length == 0) {
                return false;
            }
            for (InetAddress a : adresses) {
                if (estInterdite(a)) {
                    log.warn("URL de rappel refusée (résout vers {} non publique)", a.getHostAddress());
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            // Nom irrésoluble ou toute autre anomalie : on refuse, sans 500.
            log.warn("URL de rappel refusée (résolution impossible : {})", e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean estInterdite(InetAddress a) {
        return a.isAnyLocalAddress()
                || a.isLoopbackAddress()
                || a.isLinkLocalAddress()
                || a.isSiteLocalAddress()
                || a.isMulticastAddress()
                || estUniqueLocalIPv6(a);
    }

    /** fc00::/7 (adresses locales uniques IPv6), que les prédicats standard ne couvrent pas. */
    private boolean estUniqueLocalIPv6(InetAddress a) {
        if (!(a instanceof Inet6Address)) {
            return false;
        }
        byte[] octets = a.getAddress();
        return octets.length == 16 && (octets[0] & 0xfe) == 0xfc;
    }
}
