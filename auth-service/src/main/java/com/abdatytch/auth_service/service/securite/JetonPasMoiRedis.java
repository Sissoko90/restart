package com.abdatytch.auth_service.service.securite;

import com.abdatytch.auth_service.constants.ErrorCode;
import com.abdatytch.auth_service.exception.AuthException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

/**
 * Le jeton « ce n'est pas moi » : à usage unique, à vie courte, utilisable SANS
 * être connecté.
 *
 * <h2>Pourquoi ce jeton existe</h2>
 *
 * Une alerte de sécurité (« nouvelle connexion depuis un nouvel appareil »,
 * « 2FA activé ») doit porter un moyen d'agir qui ne suppose PAS une session :
 * la personne peut être justement en train de se faire déposséder, ou lire
 * l'alerte sur un autre appareil où elle n'est pas connectée. Le jeton voyage
 * dans le lien du courriel et dans l'action de la notification ; cliquer
 * déclenche le blocage, sans mot de passe.
 *
 * <h2>Même forme que {@code CodeDeRemiseOAuth2Redis}, et pour les mêmes raisons</h2>
 *
 * 32 octets aléatoires en base64url ; stocké dans Redis avec une échéance ;
 * <b>supprimé à la lecture</b> ({@code getAndDelete}, atomique) pour qu'un lien
 * vu dans un journal ou un en-tête {@code Referer} ne puisse pas être rejoué ;
 * jeton absent, inconnu, expiré ou déjà consommé rendent la <b>même</b> erreur,
 * pour ne rien apprendre à qui tâtonne.
 *
 * <p>L'échéance est longue (des heures), et non des minutes comme la remise
 * OAuth2 : un courriel d'alerte se lit parfois le lendemain, et l'action doit
 * rester possible le temps que le propriétaire légitime réagisse.
 */
@Slf4j
@Component
public class JetonPasMoiRedis {

    /** Ce que le jeton bloquera, à la hauteur de l'événement signalé. */
    public enum Portee {
        /** Une connexion d'un nouvel appareil : on révoque CETTE session. */
        NOUVEL_APPAREIL,
        /** Une activation de sécurité / un changement de contact : on verrouille le compte. */
        ACTIVATION
    }

    /**
     * La charge liée au jeton : qui, quelle portée, et quoi cibler.
     *
     * <p>{@code cible} dépend de la portée : l'<b>identifiant d'appareil</b>
     * (X-Device-Id) pour {@code NOUVEL_APPAREIL} — on révoque les sessions de cet
     * appareil — ; {@code null} pour {@code ACTIVATION}, qui verrouille le compte
     * entier.
     */
    public record Charge(String userId, Portee portee, String cible) {
    }

    private static final int OCTETS = 32;
    private static final SecureRandom ALEA = new SecureRandom();
    private static final String PREFIXE = "securite:pas-moi:";

    private final ReactiveRedisTemplate<String, String> redis;
    private final ObjectMapper json;
    private final Duration validite;

    public JetonPasMoiRedis(@Qualifier("reactiveRedisTemplate")
                            ReactiveRedisTemplate<String, String> redis,
                            ObjectMapper json,
                            @Value("${securite.pas-moi.validity-hours:48}")
                            long validiteEnHeures) {
        this.redis = redis;
        this.json = json;
        this.validite = Duration.ofHours(validiteEnHeures);
    }

    /**
     * Fabrique un jeton lié à {@code charge} et le rend.
     *
     * @throws AuthException si Redis est injoignable : on refuse plutôt que de
     *         rendre un jeton que la consommation ne retrouvera pas — l'alerte
     *         porterait alors une action morte.
     */
    public Mono<String> creer(Charge charge) {
        byte[] octets = new byte[OCTETS];
        ALEA.nextBytes(octets);
        String jeton = Base64.getUrlEncoder().withoutPadding().encodeToString(octets);

        return serialiser(charge)
                .flatMap(payload -> redis.opsForValue().set(cle(jeton), payload, validite))
                .flatMap(ecrit -> Boolean.TRUE.equals(ecrit)
                        ? Mono.just(jeton)
                        : Mono.error(new AuthException(ErrorCode.SERVICE_UNAVAILABLE)))
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.SERVICE_UNAVAILABLE)));
    }

    /**
     * Lit la charge et consomme le jeton (usage unique).
     *
     * @throws AuthException (INVALID_REQUEST) si le jeton est absent, inconnu,
     *         expiré ou déjà utilisé — tous le MÊME refus, sans oracle.
     */
    public Mono<Charge> consommer(String jeton) {
        if (jeton == null || jeton.isBlank()) {
            return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
        }
        return redis.opsForValue().getAndDelete(cle(jeton))
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("Jeton « pas moi » inconnu, expiré ou déjà consommé");
                    return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
                }))
                .flatMap(this::deserialiser);
    }

    private Mono<String> serialiser(Charge charge) {
        try {
            return Mono.just(json.writeValueAsString(charge));
        } catch (JsonProcessingException illisible) {
            log.error("Sérialisation de la charge « pas moi » impossible ({})",
                    illisible.getClass().getSimpleName());
            return Mono.error(new AuthException(ErrorCode.SERVICE_UNAVAILABLE));
        }
    }

    private Mono<Charge> deserialiser(String payload) {
        try {
            return Mono.just(json.readValue(payload, Charge.class));
        } catch (JsonProcessingException illisible) {
            log.error("Charge « pas moi » illisible ({})", illisible.getClass().getSimpleName());
            return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
        }
    }

    private static String cle(String jeton) {
        return PREFIXE + jeton;
    }
}
