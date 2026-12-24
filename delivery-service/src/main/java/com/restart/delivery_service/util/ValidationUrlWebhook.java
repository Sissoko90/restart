package com.restart.delivery_service.util;

import com.restart.delivery_service.exception.DeliveryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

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

    /**
     * Vrai si l'adresse n'est PAS une cible publique routable — donc interdite
     * comme destination de webhook.
     *
     * <p>Au-delà des prédicats {@link InetAddress} (boucle locale, lien-local,
     * site-local / privée, « toutes interfaces », multicast), on refuse les plages
     * que ces prédicats laissent passer alors qu'elles ne sont PAS routables sur
     * l'Internet public :
     * <ul>
     *   <li>IPv4 : {@code 0.0.0.0/8} (« ce réseau »), {@code 100.64.0.0/10}
     *       (CGNAT), {@code 192.0.0.0/24} (protocoles IETF), {@code 198.18.0.0/15}
     *       (bancs d'essai), {@code 240.0.0.0/4} (réservé + diffusion
     *       {@code 255.255.255.255}) ;</li>
     *   <li>IPv6 : unique-local {@code fc00::/7} ET surtout les formes qui
     *       EMBARQUENT une IPv4 (mappée {@code ::ffff:0:0/96}, compatible,
     *       6to4 {@code 2002::/16}, NAT64 {@code 64:ff9b::/96}) — on en extrait
     *       l'IPv4 et on la re-contrôle, sinon {@code ::ffff:169.254.169.254}
     *       contournerait la garde. Hors de ces cas, SEUL le unicast global
     *       {@code 2000::/3} est autorisé ; tout le reste est refusé.</li>
     * </ul>
     *
     * <p>Public : {@code null} compte comme interdite (défaut sûr).
     */
    public boolean estInterdite(InetAddress a) {
        if (a == null) {
            return true;
        }
        if (a.isAnyLocalAddress()
                || a.isLoopbackAddress()
                || a.isLinkLocalAddress()
                || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return true;
        }
        byte[] o = a.getAddress();
        if (o.length == 4) {
            return ipv4Interdite(o);
        }
        if (o.length == 16) {
            return ipv6Interdite(o);
        }
        return true; // forme d'adresse inconnue : refus par défaut
    }

    /** Plages IPv4 non routables sur l'Internet public (les prédicats standard en laissent passer). */
    private boolean ipv4Interdite(byte[] o) {
        int b0 = o[0] & 0xff;
        int b1 = o[1] & 0xff;
        int b2 = o[2] & 0xff;
        if (b0 == 0) return true;                                  // 0.0.0.0/8
        if (b0 == 10) return true;                                 // 10.0.0.0/8 privé
        if (b0 == 127) return true;                                // 127.0.0.0/8 boucle locale
        if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;       // 100.64.0.0/10 CGNAT
        if (b0 == 169 && b1 == 254) return true;                   // 169.254.0.0/16 lien-local
        if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;        // 172.16.0.0/12 privé
        if (b0 == 192 && b1 == 0 && b2 == 0) return true;          // 192.0.0.0/24 protocoles IETF
        if (b0 == 192 && b1 == 168) return true;                   // 192.168.0.0/16 privé
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;      // 198.18.0.0/15 bancs d'essai
        if (b0 >= 240) return true;                                // 240.0.0.0/4 réservé + 255.255.255.255
        return false;
    }

    /** IPv6 : refuse unique-local, les formes embarquant une IPv4 (re-contrôlée), et tout hors 2000::/3. */
    private boolean ipv6Interdite(byte[] o) {
        if (estMappeeOuCompatibleV4(o)) {
            return ipv4Interdite(new byte[]{o[12], o[13], o[14], o[15]});
        }
        if ((o[0] & 0xff) == 0x20 && (o[1] & 0xff) == 0x02) {       // 6to4 2002::/16
            return ipv4Interdite(new byte[]{o[2], o[3], o[4], o[5]});
        }
        if ((o[0] & 0xff) == 0x00 && (o[1] & 0xff) == 0x64
                && (o[2] & 0xff) == 0xff && (o[3] & 0xff) == 0x9b) { // NAT64 64:ff9b::/96
            return ipv4Interdite(new byte[]{o[12], o[13], o[14], o[15]});
        }
        if ((o[0] & 0xfe) == 0xfc) {                                // unique-local fc00::/7
            return true;
        }
        return (o[0] & 0xe0) != 0x20;                               // hors unicast global 2000::/3 : refus
    }

    /** ::ffff:0:0/96 (mappée) ou ::/96 (compatible) : 10 premiers octets nuls, puis 0xffff ou 0x0000. */
    private boolean estMappeeOuCompatibleV4(byte[] o) {
        for (int i = 0; i < 10; i++) {
            if (o[i] != 0) {
                return false;
            }
        }
        boolean mappee = (o[10] & 0xff) == 0xff && (o[11] & 0xff) == 0xff;
        boolean compatible = o[10] == 0 && o[11] == 0;
        return mappee || compatible;
    }
}
