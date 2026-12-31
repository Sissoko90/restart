package com.restart.notification_service.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.restart.commons.notification.CanalDeNotification;
import com.restart.commons.resilience.IDisjoncteurSortant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/**
 * La disponibilité d'un canal, décidée par l'administration.
 *
 * <h2>Deux questions, et celle-ci prime</h2>
 *
 * « La plateforme autorise-t-elle ce canal ? » n'est pas « cette personne
 * l'accepte-t-elle ? ». Le consentement est individuel ({@link ClientPreferencesUtilisateur}) ;
 * la disponibilité est globale, portée par l'administration via les clés
 * {@code notifications.*-enabled} du catalogue système de setting-service. Un
 * canal coupé ici ne part pour <b>personne</b>, quel qu'ait été son choix — on
 * ne demande pas son consentement à quelqu'un pour un canal que la plateforme
 * n'offre pas.
 *
 * <h2>Un instantané, pas un appel par envoi</h2>
 *
 * La garde est lue sur le chemin de CHAQUE notification, par un code synchrone.
 * Un appel à setting-service à chaque envoi aurait ajouté une latence et une
 * occasion de panne sur le chemin des alertes. On tient donc un instantané en
 * mémoire, rafraîchi périodiquement. Un changement de l'administration prend
 * effet à la prochaine actualisation (quelques secondes).
 *
 * <h2>Fail-open, comme le consentement</h2>
 *
 * Si setting-service n'a jamais répondu, ou si une clé est absente, le canal est
 * réputé AUTORISÉ. Traiter une panne de setting-service comme « tout coupé »
 * supprimerait tous les canaux sortants pendant l'incident — y compris les codes
 * de connexion et les alertes de sécurité. Entre laisser passer et tout couper,
 * le premier est réparable. Le repli journalise en {@code WARN} : un repli muet
 * serait le défaut, un repli qui s'annonce est une décision.
 *
 * <h2>Seuls trois canaux sont concernés</h2>
 *
 * COURRIEL, SMS, PUSH sortent de l'application. IN_APP et WEBSOCKET remettent
 * dans la boîte de la personne, sur sa propre session : ils ne sont jamais
 * « indisponibles » par décision d'administration, et {@link #autorise} les
 * laisse toujours passer.
 */
@Component
public class DisponibiliteDesCanaux {

    private static final Logger log = LoggerFactory.getLogger(DisponibiliteDesCanaux.class);

    static final String DISJONCTEUR = "setting-service-disponibilite";

    /** Non routé par la passerelle, comme tout {@code /internal/**}. */
    static final String CHEMIN = "/internal/settings/system";

    static final String EN_TETE_SECRET = "X-Internal-Secret";

    /** La clé de catalogue d'un canal → son enum. Seuls les canaux sortants y sont. */
    private static final Map<String, CanalDeNotification> CLES = Map.of(
            "notifications.courriel-enabled", CanalDeNotification.COURRIEL,
            "notifications.sms-enabled", CanalDeNotification.SMS,
            "notifications.push-enabled", CanalDeNotification.PUSH);

    private final WebClient webClient;
    private final IDisjoncteurSortant disjoncteur;
    private final String urlDuService;
    private final String secretInterne;
    private final Duration delaiMaximal;

    /**
     * L'instantané. {@code volatile} : écrit par le rafraîchisseur, lu par le
     * chemin d'envoi, sans verrou. On remplace la carte entière à chaque
     * actualisation plutôt que de la muter — un lecteur voit l'ancienne ou la
     * nouvelle, jamais une moitié.
     *
     * <p>Une clé ABSENTE vaut « autorisé » (fail-open) : voir {@link #autorise}.
     */
    private volatile Map<CanalDeNotification, Boolean> instantane = new EnumMap<>(CanalDeNotification.class);

    public DisponibiliteDesCanaux(
            WebClient.Builder constructeurWebClient,
            IDisjoncteurSortant disjoncteur,
            @Value("${setting-service.url:}") String urlDuService,
            @Value("${security.internal-secret:}") String secretInterne,
            @Value("${setting-service.timeout-seconds:3}") long delaiEnSecondes) {

        this.webClient = constructeurWebClient.build();
        this.disjoncteur = disjoncteur;
        this.urlDuService = urlDuService == null ? "" : urlDuService.trim();
        this.secretInterne = secretInterne == null ? "" : secretInterne;
        this.delaiMaximal = Duration.ofSeconds(delaiEnSecondes);

        disjoncteur.declarer(DISJONCTEUR);

        if (this.urlDuService.isBlank()) {
            log.warn("setting-service.url n'est pas configure : la disponibilite des "
                    + "canaux ne sera pas lue, et tous les canaux seront reputes "
                    + "autorises. Renseigner SETTING_SERVICE_URL.");
        }
    }

    /**
     * Ce canal est-il autorisé par l'administration ?
     *
     * @return {@code true} pour tout canal non sortant, et pour un canal sortant
     *         dont la clé est absente de l'instantané (fail-open). {@code false}
     *         seulement quand l'administration a explicitement coupé le canal.
     */
    public boolean autorise(CanalDeNotification canal) {
        // getOrDefault(..., true) porte le fail-open : un canal sortant jamais
        // chargé, ou un canal non sortant (jamais dans la carte), passe.
        return instantane.getOrDefault(canal, Boolean.TRUE);
    }

    /**
     * Rafraîchit l'instantané depuis setting-service.
     *
     * <p>{@code initialDelay = 0} : une première lecture au démarrage, pour ne
     * pas tourner tout l'intervalle sur un instantané vide (qui autorise tout).
     * {@code fixedDelay} ensuite : l'écart compte à partir de la FIN de l'appel
     * précédent, donc un setting-service lent n'empile pas les requêtes.
     */
    @Scheduled(
            initialDelayString = "0",
            fixedDelayString = "${notification.disponibilite.refresh-ms:30000}")
    void rafraichir() {
        if (urlDuService.isBlank()) {
            return;
        }

        Mono<Map<CanalDeNotification, Boolean>> appel = webClient.get()
                .uri(urlDuService + CHEMIN)
                .header(EN_TETE_SECRET, secretInterne)
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, reponse -> Mono.empty())
                .bodyToFlux(ReglageSysteme.class)
                .filter(r -> r.key() != null && CLES.containsKey(r.key()))
                .<Map<CanalDeNotification, Boolean>>collect(
                        () -> new EnumMap<>(CanalDeNotification.class),
                        (carte, r) -> carte.put(CLES.get(r.key()),
                                // Toute valeur autre que « true » coupe le canal :
                                // une valeur abimee ne doit pas rouvrir un canal
                                // que l'administration pensait avoir ferme.
                                "true".equalsIgnoreCase(r.value() == null ? "" : r.value().strip())));

        disjoncteur.proteger(DISJONCTEUR, appel.timeout(delaiMaximal))
                .subscribe(
                        carte -> {
                            // Journalise seulement QUAND l'etat change (premiere
                            // lecture comprise) : un INFO toutes les 30 s serait
                            // du bruit, mais savoir qu'un canal vient d'etre coupe
                            // — ou que la toute premiere lecture a bien ramene les
                            // trois cles depuis setting-service — a de la valeur.
                            if (!carte.equals(this.instantane)) {
                                log.info("Disponibilite des canaux relue depuis setting-service : {}",
                                        carte.isEmpty()
                                                ? "aucune cle notifications.*-enabled trouvee "
                                                        + "(tous canaux reputes autorises)"
                                                : carte);
                            }
                            this.instantane = carte;
                        },
                        erreur -> log.warn("Disponibilite des canaux non relue ({}) : "
                                        + "l'instantane precedent reste en vigueur",
                                erreur.getClass().getSimpleName()));
    }

    /**
     * Un réglage système, tel que setting-service le rend. Deux champs utiles ;
     * {@code ignoreUnknown} pour que l'ajout d'un champ côté serveur ne casse
     * pas ce client.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReglageSysteme(String key, String value) {
    }
}
