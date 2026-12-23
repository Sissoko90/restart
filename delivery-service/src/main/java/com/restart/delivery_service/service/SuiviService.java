package com.restart.delivery_service.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.restart.delivery_service.dto.request.PositionRequest;
import com.restart.delivery_service.dto.response.PointTrace;
import com.restart.delivery_service.dto.response.PositionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * La position courante du livreur, en Redis, pour le suivi temps réel (P3).
 *
 * <h2>Redis et pas la base, par nature</h2>
 *
 * Un point GPS arrive plusieurs fois par minute et ne vaut que tant qu'il est
 * récent. L'écrire en R2DBC à chaque relevé serait coûteux et sans objet : on
 * garde UNE position courante par mission, sous {@code delivery:suivi:{id}},
 * avec un TTL — passé ce délai sans relevé, la position disparaît d'elle-même
 * (le livreur a coupé l'appli, la course est finie). Rien de durable, donc rien
 * à migrer ni à sauvegarder.
 *
 * <h2>Portée vérifiée AILLEURS</h2>
 *
 * Ce service est un simple dépôt : il n'applique aucune règle d'accès.
 * {@code LivraisonService} vérifie la portée (livreur affecté pour écrire,
 * acheteur ou livreur pour lire) AVANT d'appeler ici, comme pour les autres
 * gestes. Ne pas y rajouter de contrôle d'identité : il n'a pas les dépôts pour
 * le faire correctement, et le dédoubler inviterait à les diverger.
 *
 * <h2>L'horodatage vient du serveur</h2>
 *
 * {@code majLe} est posé ici, pas par le terminal : « à quand remonte cette
 * position » ne doit pas dépendre d'une horloge qu'on ne maîtrise pas.
 */
@Service
public class SuiviService {

    private static final Logger log = LoggerFactory.getLogger(SuiviService.class);

    private static final String PREFIXE = "delivery:suivi:";
    private static final String PREFIXE_THROTTLE = "delivery:suivi:maj:";
    private static final String PREFIXE_PROCHE = "delivery:suivi:proche:";
    private static final String PREFIXE_TRACE = "delivery:trace:";
    private static final String PREFIXE_TRACE_THROTTLE = "delivery:trace:maj:";

    private final ReactiveStringRedisTemplate redis;
    private final Duration ttl;
    private final Duration intervalleMin;
    private final int traceMax;
    private final Duration traceIntervalle;

    // ObjectMapper DÉDIÉ à la (dé)sérialisation Redis : Jackson 2 + module temps,
    // instants en ISO (pas en timestamp), tolérant aux champs inconnus pour qu'un
    // ajout de champ futur ne casse pas la lecture d'une position déjà stockée.
    private final ObjectMapper json = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public SuiviService(ReactiveStringRedisTemplate redis,
                        @Value("${delivery.suivi.ttl-minutes:15}") long ttlMinutes,
                        @Value("${delivery.suivi.intervalle-min-secondes:2}") long intervalleSecondes,
                        @Value("${delivery.suivi.trace-max:60}") int traceMax,
                        @Value("${delivery.suivi.trace-intervalle-secondes:30}") long traceIntervalleSecondes) {
        this.redis = redis;
        this.ttl = Duration.ofMinutes(ttlMinutes);
        this.intervalleMin = Duration.ofSeconds(Math.max(0, intervalleSecondes));
        this.traceMax = Math.max(1, traceMax);
        this.traceIntervalle = Duration.ofSeconds(Math.max(0, traceIntervalleSecondes));
    }

    /**
     * Enregistre la position courante de la mission. Anti-flood : si un relevé a
     * été accepté il y a moins de {@code intervalle-min-secondes}, celui-ci est
     * ignoré EN SILENCE (on rend {@code Mono<Void>} vide) — le suivant arrive de
     * toute façon vite, et refuser par une erreur ferait échouer un client
     * normal qui relève un peu trop souvent.
     */
    public Mono<Void> ecrire(UUID deliveryId, PositionRequest req) {
        // Position courante et point de piste partagent le MÊME horodatage : ce
        // sont deux vues du même relevé, pas deux instants.
        Instant maintenant = Instant.now();
        PositionResponse position = new PositionResponse(
                req.latitude(), req.longitude(), req.capDegres(),
                req.vitesseKmh(), req.precisionMetres(), maintenant);
        PointTrace point = new PointTrace(req.latitude(), req.longitude(), maintenant);

        // Les deux écritures ont des cadences propres (la position est fine, la
        // piste plus espacée) : on les mène de front, chacune gardée par son
        // propre anti-flood.
        return Mono.when(ecrireCourante(deliveryId, position), ajouterTrace(deliveryId, point));
    }

    /** La dernière position connue, ou vide si aucune (livreur pas encore en mouvement). */
    public Mono<PositionResponse> derniere(UUID deliveryId) {
        return redis.opsForValue().get(cle(deliveryId))
                .flatMap(valeur -> deserialiser(deliveryId, valeur));
    }

    /**
     * La piste de pain : les positions récentes, du plus ancien au plus récent,
     * pour tracer le chemin parcouru. Liste vide tant qu'aucun point n'a été
     * relevé. Un point illisible est sauté, pas une erreur : la piste est une
     * aide à l'affichage, jamais une pièce dont dépend le suivi.
     */
    public Mono<List<PointTrace>> trace(UUID deliveryId) {
        return redis.opsForList().range(traceCle(deliveryId), 0, -1)
                .flatMap(valeur -> deserialiserTrace(deliveryId, valeur))
                .collectList();
    }

    /**
     * Oublie la position ET la piste (mission close, annulée, ou effacement).
     * Idempotent : supprimer une clé absente ne coûte rien.
     */
    public Mono<Void> purger(UUID deliveryId) {
        return redis.delete(cle(deliveryId), traceCle(deliveryId)).then();
    }

    /**
     * Pose, en SET NX, le drapeau « proximité déjà annoncée » pour cette mission.
     * {@code true} = c'était la PREMIÈRE fois (au déclencheur de notifier) ;
     * {@code false} = l'annonce a déjà été faite (ne pas la répéter à chaque
     * relevé). Le drapeau expire au bout de {@code ttl} : un seul « livreur
     * proche » par mission tant qu'il tient.
     */
    public Mono<Boolean> marquerProche(UUID deliveryId, Duration ttl) {
        return redis.opsForValue().setIfAbsent(PREFIXE_PROCHE + deliveryId, "1", ttl);
    }

    // ------------------------------------------------------------------

    /** Écrit la position courante (TTL) si l'anti-flood fin l'autorise. */
    private Mono<Void> ecrireCourante(UUID deliveryId, PositionResponse position) {
        return autoriseMaintenant(deliveryId)
                .flatMap(ok -> Boolean.TRUE.equals(ok)
                        ? serialiser(position).flatMap(valeur ->
                                redis.opsForValue().set(cle(deliveryId), valeur, ttl).then())
                        : Mono.empty());
    }

    /**
     * Ajoute un point à la piste si l'anti-flood PROPRE à la piste l'autorise
     * (cadence plus espacée que la position courante), puis borne la file aux
     * {@code trace-max} derniers points et rafraîchit le TTL. La file disparaît
     * donc comme la position : passé le TTL sans relevé, plus de piste.
     */
    private Mono<Void> ajouterTrace(UUID deliveryId, PointTrace point) {
        return autoriseTrace(deliveryId)
                .flatMap(ok -> Boolean.TRUE.equals(ok)
                        ? serialiserTrace(point).flatMap(valeur ->
                                redis.opsForList().rightPush(traceCle(deliveryId), valeur)
                                        .then(redis.opsForList().trim(traceCle(deliveryId), -traceMax, -1))
                                        .then(redis.expire(traceCle(deliveryId), ttl))
                                        .then())
                        : Mono.empty());
    }

    /**
     * Pose un jeton d'anti-flood en SET NX avec expiration = intervalle minimal.
     * {@code true} = c'était libre, on écrit ; {@code false} = un relevé est déjà
     * passé dans la fenêtre, on saute. Intervalle nul = toujours autorisé.
     */
    private Mono<Boolean> autoriseMaintenant(UUID deliveryId) {
        if (intervalleMin.isZero()) {
            return Mono.just(true);
        }
        return redis.opsForValue().setIfAbsent(throttle(deliveryId), "1", intervalleMin);
    }

    /** Anti-flood dédié à la piste : un point au plus par {@code trace-intervalle}. */
    private Mono<Boolean> autoriseTrace(UUID deliveryId) {
        if (traceIntervalle.isZero()) {
            return Mono.just(true);
        }
        return redis.opsForValue().setIfAbsent(traceThrottle(deliveryId), "1", traceIntervalle);
    }

    private Mono<String> serialiser(PositionResponse position) {
        return Mono.fromCallable(() -> json.writeValueAsString(position));
    }

    private Mono<String> serialiserTrace(PointTrace point) {
        return Mono.fromCallable(() -> json.writeValueAsString(point));
    }

    private Mono<PointTrace> deserialiserTrace(UUID deliveryId, String valeur) {
        return Mono.fromCallable(() -> json.readValue(valeur, PointTrace.class))
                .onErrorResume(e -> {
                    // Même règle qu'à la position : un point illisible est sauté,
                    // pas journalisé en clair (coordonnées = donnée personnelle).
                    log.warn("Point de piste illisible pour la mission {} : {}",
                            deliveryId, e.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    private Mono<PositionResponse> deserialiser(UUID deliveryId, String valeur) {
        return Mono.fromCallable(() -> json.readValue(valeur, PositionResponse.class))
                .onErrorResume(e -> {
                    // Une valeur illisible (format changé, données corrompues) ne
                    // doit pas faire échouer le suivi : on l'ignore comme une
                    // position absente. Elle sera remplacée au prochain relevé.
                    // On ne journalise NI la valeur (coordonnées GPS = donnée
                    // personnelle) NI le message Jackson (qui recopie le contenu) :
                    // seuls l'id de mission et la classe d'erreur suffisent à tracer.
                    log.warn("Position illisible pour la mission {} : {}",
                            deliveryId, e.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    private String cle(UUID deliveryId) {
        return PREFIXE + deliveryId;
    }

    private String throttle(UUID deliveryId) {
        return PREFIXE_THROTTLE + deliveryId;
    }

    private String traceCle(UUID deliveryId) {
        return PREFIXE_TRACE + deliveryId;
    }

    private String traceThrottle(UUID deliveryId) {
        return PREFIXE_TRACE_THROTTLE + deliveryId;
    }
}
