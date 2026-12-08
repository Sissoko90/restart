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
 * Le jeton de <b>définition de mot de passe</b> : à usage unique, à vie courte,
 * utilisable SANS être connecté.
 *
 * <h2>Pourquoi ce jeton existe</h2>
 *
 * Quand un administrateur provisionne un compte « par invitation » (sans fixer
 * de mot de passe), la personne doit pouvoir <b>définir elle-même</b> son mot de
 * passe. Plutôt que de transmettre un mot de passe en clair par courriel ou SMS
 * — qui resterait lisible dans la boîte, le journal de l'opérateur télécom, une
 * sauvegarde — on envoie un LIEN portant ce jeton. Aucun secret ne transite :
 * le mot de passe n'existe qu'au moment où la personne le tape, sur une page à
 * elle. Utiliser le lien prouve en outre le contrôle du canal (courriel ou
 * téléphone), ce qui <b>vérifie le contact</b> du même coup.
 *
 * <h2>Même forme que {@code JetonPasMoiRedis}, et pour les mêmes raisons</h2>
 *
 * 32 octets aléatoires en base64url ; stocké dans Redis avec une échéance ;
 * <b>supprimé à la lecture</b> ({@code getAndDelete}, atomique) pour qu'un lien
 * vu dans un journal ou un en-tête {@code Referer} ne puisse pas être rejoué ;
 * jeton absent, inconnu, expiré ou déjà consommé rendent la <b>même</b> erreur,
 * sans rien apprendre à qui tâtonne. L'échéance est longue (des heures) : une
 * invitation se lit parfois le lendemain.
 */
@Slf4j
@Component
public class JetonDefinitionMotDePasseRedis {

    /**
     * La charge liée au jeton.
     *
     * <p>{@code canal} est le moyen par lequel le lien a été envoyé (« EMAIL » ou
     * « SMS ») : définir le mot de passe par ce lien vérifie le contact
     * correspondant, et rien d'autre.
     */
    public record Charge(String userId, String canal) {
    }

    private static final int OCTETS = 32;
    private static final SecureRandom ALEA = new SecureRandom();
    private static final String PREFIXE = "compte:definir-mdp:";

    private final ReactiveRedisTemplate<String, String> redis;
    private final ObjectMapper json;
    private final Duration validite;

    public JetonDefinitionMotDePasseRedis(@Qualifier("reactiveRedisTemplate")
                                          ReactiveRedisTemplate<String, String> redis,
                                          ObjectMapper json,
                                          @Value("${compte.definir-mdp.validity-hours:48}")
                                          long validiteEnHeures) {
        this.redis = redis;
        this.json = json;
        this.validite = Duration.ofHours(validiteEnHeures);
    }

    /**
     * Fabrique un jeton lié à {@code charge} et le rend.
     *
     * @throws AuthException si Redis est injoignable : on refuse plutôt que de
     *         rendre un jeton que la consommation ne retrouverait pas — l'invitation
     *         porterait alors un lien mort.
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
                    log.warn("Jeton de définition de mot de passe inconnu, expiré ou déjà consommé");
                    return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
                }))
                .flatMap(this::deserialiser);
    }

    private Mono<String> serialiser(Charge charge) {
        try {
            return Mono.just(json.writeValueAsString(charge));
        } catch (JsonProcessingException illisible) {
            log.error("Sérialisation de la charge « définir-mdp » impossible ({})",
                    illisible.getClass().getSimpleName());
            return Mono.error(new AuthException(ErrorCode.SERVICE_UNAVAILABLE));
        }
    }

    private Mono<Charge> deserialiser(String payload) {
        try {
            return Mono.just(json.readValue(payload, Charge.class));
        } catch (JsonProcessingException illisible) {
            log.error("Charge « définir-mdp » illisible ({})", illisible.getClass().getSimpleName());
            return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
        }
    }

    private static String cle(String jeton) {
        return PREFIXE + jeton;
    }
}
