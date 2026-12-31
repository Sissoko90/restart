package com.restart.auth_service.service.impl;

import com.restart.auth_service.client.InterfaceServiceClient;
import com.restart.auth_service.constants.ErrorCode;
import com.restart.auth_service.dto.response.SessionResponse;
import com.restart.auth_service.entities.RefreshToken;
import com.restart.auth_service.event.SessionEventPublisher;
import com.restart.auth_service.exception.AuthException;
import com.restart.auth_service.repository.RefreshTokenRepository;
import com.restart.auth_service.service.ISessionService;
import com.restart.commons.security.EmpreinteDeSecret;
import com.restart.commons.session.SessionRevokedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Sessions ouvertes : voir {@link ISessionService} pour le pourquoi.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SessionServiceImpl implements ISessionService {

    /**
     * TTL de l'entrée de liste noire posée à la passerelle pour le jeton d'accès
     * d'une session fermée. Généreux à dessein : le {@code jti} est unique, donc
     * une entrée qui vit plus longtemps que le jeton n'a aucun effet de bord,
     * alors qu'une entrée trop courte laisserait le jeton ressusciter. Une heure
     * couvre confortablement le TTL (15 min) du jeton d'accès.
     */
    private static final long REVOCATION_TTL_MS = 3_600_000L;

    private final RefreshTokenRepository refreshTokenRepository;
    private final InterfaceServiceClient interfaceServiceClient;

    /**
     * Avertit notification-service des appareils dont la session est fermée, pour
     * qu'il cesse d'y pousser. Best-effort (voir {@link SessionEventPublisher}).
     */
    private final SessionEventPublisher sessionEventPublisher;

    @Override
    public Flux<SessionResponse> sessions(String userId, String jetonCourant) {
        return refreshTokenRepository.findByUserIdAndIsRevokedFalse(userId)
                // Une session echue est toujours en base jusqu'au nettoyage
                // periodique. La montrer ferait croire a un acces ouvert qui
                // n'existe plus, et pousserait a « fermer » une session deja
                // morte — en laissant la vraie ouverte.
                .filter(session -> !estEchue(session))
                .sort(Comparator.comparing(RefreshToken::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(session -> SessionResponse.de(session,
                        estLaCourante(session, jetonCourant)));
    }

    @Override
    public Mono<Void> fermer(String userId, String sessionId) {
        return refreshTokenRepository.findById(sessionId)
                // L'appartenance est verifiee, et le refus est un 404.
                //
                // Rendre 403 sur la session d'autrui confirmerait qu'elle
                // existe : en parcourant des identifiants, on denombrerait les
                // sessions de la plateforme. C'est la regle de ce depot, deja
                // appliquee sur la passerelle.
                .filter(session -> userId.equals(session.getUserId()))
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("Fermeture refusee : session {} absente ou d'un autre compte "
                            + "que {}", sessionId, userId);
                    return Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND));
                }))
                .flatMap(this::revoquer)
                .flatMap(session -> publierAppareilRevoque(userId, session.getDeviceId()))
                .then();
    }

    @Override
    public Mono<Long> fermerToutes(String userId, boolean conserverLaCourante,
                                   String jetonCourant) {
        if (conserverLaCourante && (jetonCourant == null || jetonCourant.isBlank())) {
            // Sans le jeton de l'appelant, « conserver la courante » ne peut
            // rien conserver : l'operation fermerait TOUT en ayant promis le
            // contraire, et deconnecterait la personne qui demandait justement
            // a rester connectee. Mieux vaut refuser.
            return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
        }

        return refreshTokenRepository.findByUserIdAndIsRevokedFalse(userId)
                .filter(session -> !(conserverLaCourante
                        && estLaCourante(session, jetonCourant)))
                .flatMap(this::revoquer)
                .collectList()
                .flatMap(revoquees -> publierAppareilsRevoques(userId, revoquees)
                        .thenReturn((long) revoquees.size()))
                .doOnSuccess(nombre -> log.info(
                        "{} session(s) fermee(s) pour {} (courante conservee : {})",
                        nombre, userId, conserverLaCourante));
    }

    @Override
    public Mono<Long> fermerAppareil(String userId, String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return Mono.just(0L);
        }
        return refreshTokenRepository.findByUserIdAndIsRevokedFalse(userId)
                .filter(session -> deviceId.equals(session.getDeviceId()))
                .flatMap(this::revoquer)
                .count()
                // Prévenir même quand rien n'a été coupé (session déjà expirée) :
                // « ce n'était pas moi » doit cesser le push sur l'appareil suspect
                // quoi qu'il arrive. Le retrait aval est idempotent.
                .flatMap(nombre -> publierAppareilRevoque(userId, deviceId).thenReturn(nombre))
                .doOnSuccess(nombre -> log.info(
                        "{} session(s) de l'appareil fermée(s) pour {} (« ce n'est pas moi »)",
                        nombre, userId));
    }

    /**
     * Avertit notification-service qu'un appareil est révoqué, s'il est identifié.
     * Best-effort : la publication ne doit jamais faire échouer la fermeture.
     */
    private Mono<Void> publierAppareilRevoque(String userId, String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return Mono.empty();
        }
        return sessionEventPublisher.publishRevoked(SessionRevokedEvent.of(
                userId, deviceId, SessionRevokedEvent.Reason.REVOCATION_DISTANTE));
    }

    /** Un événement par appareil DISTINCT effectivement révoqué. */
    private Mono<Void> publierAppareilsRevoques(String userId, List<RefreshToken> revoquees) {
        return Flux.fromIterable(revoquees)
                // Filtrer AVANT de projeter : Reactor interdit un null dans le flux.
                .filter(session -> session.getDeviceId() != null
                        && !session.getDeviceId().isBlank())
                .map(RefreshToken::getDeviceId)
                .distinct()
                .flatMap(deviceId -> publierAppareilRevoque(userId, deviceId))
                .then();
    }

    private Mono<RefreshToken> revoquer(RefreshToken session) {
        session.setIsRevoked(true);
        session.setRevokedAt(LocalDateTime.now());
        return refreshTokenRepository.save(session)
                .flatMap(enregistre -> revoquerLeJetonDacces(enregistre).thenReturn(enregistre));
    }

    /**
     * Expulse l'appareil <b>immédiatement</b> : demande à interface-service de
     * mettre le jeton d'accès de cette session en liste noire, dans le magasin
     * que la passerelle consulte à chaque requête.
     *
     * <p><b>Best-effort.</b> Un échec de cet appel ne doit PAS faire échouer la
     * fermeture : le refresh token est déjà révoqué (plus de renouvellement), et
     * le TTL court du jeton d'accès borne sa survie. On journalise et on
     * continue — refuser la fermeture parce que l'expulsion immédiate a raté
     * laisserait la session OUVERTE, ce qui est pire.
     *
     * <p>Sans {@code accessJti} (session d'avant ce mécanisme), on ne révoque
     * rien de ciblé : même repli.
     */
    private Mono<Void> revoquerLeJetonDacces(RefreshToken session) {
        String jti = session.getAccessJti();
        if (jti == null || jti.isBlank()) {
            return Mono.empty();
        }
        return interfaceServiceClient.revokeToken(jti, REVOCATION_TTL_MS)
                .onErrorResume(e -> {
                    log.warn("Expulsion immediate du jeton d'acces {} echouee "
                            + "(la session reste fermee) : {}", jti, e.getMessage());
                    return Mono.empty();
                });
    }

    private static boolean estEchue(RefreshToken session) {
        return session.getExpiresAt() != null
                && session.getExpiresAt().isBefore(LocalDateTime.now());
    }

    /**
     * La session de l'appelant.
     *
     * <p>La comparaison porte sur des <b>empreintes</b> : la base ne garde plus
     * le secret, seulement son SHA-256. On calcule donc l'empreinte du jeton
     * presente pour la confronter a celle de la ligne. Comparer le jeton
     * presente a la valeur stockee — ce que faisait ce code — ne rendrait plus
     * jamais vrai, et « conserver la session courante » fermerait <b>toutes</b>
     * les sessions, y compris celle de l'appelant.
     *
     * <p>Comparaison par {@link Objects#equals} et non par {@code ==} : les deux
     * chaines viennent de sources differentes — l'une de la base, l'autre du
     * corps de la requete — et ne sont jamais le meme objet.
     *
     * <p>Une comparaison en temps constant n'est pas necessaire ici : ce qui est
     * compare est une empreinte, et la connaitre ne permet pas de
     * s'authentifier — il faudrait son antecedent. Et cette methode ne decide
     * pas d'un acces, seulement de quelle session echappe a une fermeture
     * demandee par son proprietaire.
     *
     * <p>Un {@code jetonCourant} nul ne marque aucune session, ce qui est le
     * comportement voulu : l'appelant ne le presente pas toujours.
     */
    private static boolean estLaCourante(RefreshToken session, String jetonCourant) {
        return jetonCourant != null && !jetonCourant.isBlank()
                && Objects.equals(session.getEmpreinte(),
                        EmpreinteDeSecret.empreinte(jetonCourant));
    }
}
