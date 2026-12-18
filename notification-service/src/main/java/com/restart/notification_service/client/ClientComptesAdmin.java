package com.restart.notification_service.client;

import com.restart.commons.resilience.IDisjoncteurSortant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;

/**
 * La liste des comptes ADMINISTRATEURS, demandée à auth-service.
 *
 * <p>Sert à DIFFUSER une notification à l'administration : une demande adressée
 * au destinataire spécial « role:ADMIN » est détendue en une remise par admin.
 * auth-service détient les rôles ; les recopier ici serait une seconde vérité.
 *
 * <p>Une panne rend une liste VIDE (pas d'erreur) : la diffusion admin est un
 * confort opérationnel, elle ne doit pas bloquer le pipeline. Mais comme la
 * remise individuelle qui suit est, elle, reprise en cas d'échec, l'admin
 * finira par être prévenu dès qu'auth-service répond.
 */
@Component
public class ClientComptesAdmin {

    private static final Logger log = LoggerFactory.getLogger(ClientComptesAdmin.class);

    static final String DISJONCTEUR = "auth-service-admins";
    static final String CHEMIN = "/internal/auth/admins";
    static final String EN_TETE_SECRET = "X-Internal-Secret";

    private static final ParameterizedTypeReference<List<String>> LISTE =
            new ParameterizedTypeReference<>() { };

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    public ClientComptesAdmin(WebClient.Builder constructeurWebClient,
                              IDisjoncteurSortant disjoncteur,
                              @Value("${auth-service.url:}") String urlDuService,
                              @Value("${security.internal-secret:}") String secretInterne,
                              @Value("${auth-service.timeout-seconds:3}") long delaiEnSecondes) {
        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);
        disjoncteur.declarer(DISJONCTEUR);
        if (this.urlDuService.isBlank()) {
            log.error("auth-service.url n'est pas configure : les notifications a "
                    + "l'administration ne pourront pas etre diffusees.");
        }
    }

    /** Les identifiants des comptes admins (liste vide en cas de panne). */
    public Mono<List<String>> idsDesAdmins() {
        if (urlDuService.isBlank()) {
            return Mono.just(List.of());
        }
        Mono<List<String>> appel = webClient.get()
                .uri(urlDuService + CHEMIN)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .bodyToMono(LISTE)
                .defaultIfEmpty(List.of());
        return disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .onErrorResume(erreur -> {
                    log.warn("Liste des admins non obtenue ({}) : diffusion admin reportee",
                            erreur.getClass().getSimpleName());
                    return Mono.just(List.of());
                });
    }
}
